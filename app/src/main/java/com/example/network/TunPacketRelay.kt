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
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.ArrayDeque
import java.util.TreeMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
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
    private val onQuicRejected: () -> Unit = {},
    private val onHostConnectError: (() -> Unit)? = null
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
        private const val UPLOAD_QUEUE_CAPACITY_CHUNKS = 1024
        private const val UPLOAD_QUEUE_SOFT_LIMIT_BYTES = 512 * 1024
        private const val MAX_OUT_OF_ORDER_SEGMENTS = 16
        private const val MAX_IN_FLIGHT_BYTES = 1024 * 1024L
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

        internal fun computeSweeperDelayMs(
            activeSessionCount: Int,
            hasUnackedSegments: Boolean = true
        ): Long = if (activeSessionCount > 0 && hasUnackedSegments) {
            SWEEPER_ACTIVE_INTERVAL_MS
        } else {
            SWEEPER_IDLE_INTERVAL_MS
        }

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

        /**
         * Zero-intermediate-array IPv4+TCP packet encoder copying payload directly from [payloadBuf]
         * (`[payloadOffset, payloadOffset + payloadLength)`) into a pre-allocated [out] packet slab.
         */
        fun writeIpv4TcpPacketFromByteBuffer(
            out: ByteArray,
            srcIp: ByteArray,
            dstIp: ByteArray,
            srcPort: Int,
            dstPort: Int,
            seqNum: Long,
            ackNum: Long,
            flags: Int,
            payloadBuf: ByteBuffer,
            payloadOffset: Int,
            payloadLength: Int,
            windowSize: Int = 65535
        ): Int {
            val ipHeaderLen = 20
            val tcpHeaderLen = 20
            val safePayloadLen = payloadLength.coerceAtLeast(0)
            val totalLen = ipHeaderLen + tcpHeaderLen + safePayloadLen

            out[0] = 0x45
            out[1] = 0x00
            writeU16(out, 2, totalLen)
            writeU16(out, 4, ipIdCounter.getAndIncrement() and 0xFFFF)
            writeU16(out, 6, 0x4000)
            out[8] = 64
            out[9] = PROTOCOL_TCP.toByte()
            System.arraycopy(srcIp, 0, out, 12, 4)
            System.arraycopy(dstIp, 0, out, 16, 4)
            writeU16(out, 10, computeIpHeaderChecksum(out, 0, ipHeaderLen))

            writeU16(out, ipHeaderLen, srcPort)
            writeU16(out, ipHeaderLen + 2, dstPort)
            writeU32(out, ipHeaderLen + 4, seqNum)
            writeU32(out, ipHeaderLen + 8, ackNum)
            out[ipHeaderLen + 12] = 0x50
            out[ipHeaderLen + 13] = (flags and 0xFF).toByte()
            writeU16(out, ipHeaderLen + 14, windowSize.coerceIn(0, 65535))
            writeU16(out, ipHeaderLen + 16, 0)
            writeU16(out, ipHeaderLen + 18, 0)
            if (safePayloadLen > 0) {
                val dup = payloadBuf.duplicate()
                dup.position(payloadOffset)
                dup.get(out, ipHeaderLen + tcpHeaderLen, safePayloadLen)
            }

            val tcpChecksum = computeTransportChecksumAt(
                srcIp = srcIp,
                srcIpOffset = 0,
                dstIp = dstIp,
                dstIpOffset = 0,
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

    internal class UnackedSegment(
        val seqStart: Long,
        val payloadLen: Int,
        val packetBytes: ByteArray,
        @Volatile var lastSentMs: Long,
        @Volatile var retries: Int = 0,
        val packetLength: Int = packetBytes.size,
        private val pooledLease: PooledByteBuffer? = null
    ) {
        val seqEnd: Long get() = (seqStart + payloadLen.toLong()) and 0xFFFFFFFFL
        private val refCount = AtomicInteger(1)
        private val queueReleased = AtomicBoolean(false)

        fun retainForEgress(): Boolean {
            while (true) {
                val cur = refCount.get()
                if (cur <= 0) return false
                if (refCount.compareAndSet(cur, cur + 1)) return true
            }
        }

        fun releaseEgressRef() {
            if (refCount.decrementAndGet() == 0) {
                pooledLease?.close()
            }
        }

        fun releaseFromUnackedQueue() {
            if (queueReleased.compareAndSet(false, true)) {
                if (refCount.decrementAndGet() == 0) {
                    pooledLease?.close()
                }
            }
        }
    }

    private class TunEgressItem(
        val bytes: ByteArray,
        val length: Int,
        val pooledSegment: UnackedSegment? = null,
        val pooledLease: PooledByteBuffer? = null
    )

    internal enum class MuxState {
        CONNECTING,
        SOCKS_WRITING,
        SOCKS_READING,
        ESTABLISHED,
        FALLBACK_BLOCKING
    }

    private val maxTcpMss: Int = (mtu.coerceIn(1280, 1500) - 40).coerceIn(MIN_TCP_MSS, MAX_TCP_MSS)

    internal inner class TcpSession(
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
        val nioUploadChunks = ArrayDeque<ByteArray>()
        var nioHeadOffset: Int = 0
        var uploadWriteArmed: Boolean = false
        var upstreamOutputShutdown: Boolean = false
        @Volatile var useNioMux: Boolean = false
        val uploadChannel: Channel<ByteArray> by lazy { Channel(capacity = UPLOAD_QUEUE_CAPACITY_CHUNKS) }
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
        @Volatile var clientWindowBytes: Long = initialClientWindow.toLong().coerceIn(0L, MAX_IN_FLIGHT_BYTES)
        val unackedSegments = ArrayDeque<UnackedSegment>()
        @Volatile var dupAckCount: Int = 0
        @Volatile var serverFinSent: Boolean = false
        @Volatile var downloadPausedForWindow: Boolean = false
        @Volatile var windowSignal: CompletableDeferred<Unit> = CompletableDeferred()

        @Volatile var synAckSent: Boolean = false
        @Volatile var socket: Socket? = null
        @Volatile var channel: SocketChannel? = null
        @Volatile var selectionKey: SelectionKey? = null
        @Volatile var muxState: MuxState = MuxState.CONNECTING
        @Volatile var connectStartNano: Long = System.nanoTime()
        @Volatile var finSentNano: Long = 0L
        var totalDownBytes: Long = 0L
        var socksWriteBuf: ByteBuffer? = null
        var socksReplyBuf: ByteArray? = null
        var socksReplyRead: Int = 0
        var socksBindExpectedTotal: Int = -1
        @Volatile var upstreamInputClosed: Boolean = false
        @Volatile var readerJob: Job? = null
        @Volatile var writerJob: Job? = null
        @Volatile var lastActivityMs: Long = System.currentTimeMillis()
        private val closedFlag = AtomicBoolean(false)

        val isClosed: Boolean get() = closedFlag.get()

        fun advertisedReceiveWindow(): Int {
            val availBytes = (UPLOAD_QUEUE_SOFT_LIMIT_BYTES - queuedUploadBytes.get()).coerceAtLeast(0)
            val scaled = (availBytes ushr serverWindowShift).coerceIn(0, 65535)
            // SWS avoidance: advertise 0 instead of a sub-MSS sliver so sender waits for a full segment window
            if ((scaled shl serverWindowShift) < effectiveMss) {
                advertisedZeroWindow = true
                return 0
            }
            advertisedZeroWindow = false
            return scaled
        }

        fun effectiveSendWindow(): Long =
            clientWindowBytes.coerceIn(0L, MAX_IN_FLIGHT_BYTES)

        internal fun availableSendWindowLocked(): Long {
            val diff = seqDiff(serverSeq, clientAckedSeq)
            val inFlight = if (diff > 0) diff.toLong() else 0L
            return (effectiveSendWindow() - inFlight).coerceAtLeast(0L)
        }

        fun hasUnackedSegments(): Boolean = synchronized(txLock) { unackedSegments.isNotEmpty() }

        fun recordSentSegmentBatch(segments: List<UnackedSegment>) {
            if (segments.isEmpty()) return
            val wasEmpty: Boolean
            synchronized(txLock) {
                if (isClosed) {
                    for (i in 0 until segments.size) {
                        segments[i].releaseFromUnackedQueue()
                    }
                    return
                }
                wasEmpty = unackedSegments.isEmpty()
                for (i in 0 until segments.size) {
                    val seg = segments[i]
                    unackedSegments.addLast(seg)
                    serverSeq = (seg.seqStart + seg.payloadLen.toLong()) and 0xFFFFFFFFL
                }
            }
            if (wasEmpty) {
                sweeperWakeup.trySend(Unit)
            }
        }

        fun onClientAck(ackNum: Long, windowBytes: Long, isPureDupAckCandidate: Boolean = true) {
            var fastRetransmitSeg: UnackedSegment? = null
            var shouldWakeWriter = false
            var shouldRearmMuxRead = false
            synchronized(txLock) {
                val prevWindow = clientWindowBytes
                clientWindowBytes = windowBytes
                val advance = seqDiff(ackNum, clientAckedSeq)
                if (advance > 0 && advance <= MAX_IN_FLIGHT_BYTES * 2) {
                    clientAckedSeq = ackNum
                    dupAckCount = 0
                    while (unackedSegments.isNotEmpty()) {
                        val head = unackedSegments.peekFirst() ?: break
                        if (seqDiff(ackNum, head.seqEnd) >= 0) {
                            unackedSegments.removeFirst()
                            head.releaseFromUnackedQueue()
                        } else {
                            break
                        }
                    }
                    shouldWakeWriter = true
                } else if (advance == 0 && isPureDupAckCandidate && windowBytes == prevWindow && unackedSegments.isNotEmpty()) {
                    // RFC 5681: only pure empty ACKs with unchanged window count as duplicate ACKs
                    dupAckCount++
                    if (dupAckCount == 3) {
                        val oldest = unackedSegments.peekFirst()
                        if (oldest != null) {
                            oldest.lastSentMs = System.currentTimeMillis()
                            if (oldest.retainForEgress()) {
                                fastRetransmitSeg = oldest
                            }
                        }
                    }
                }
                if (windowBytes > prevWindow || windowBytes >= effectiveMss) {
                    shouldWakeWriter = true
                }
                if (downloadPausedForWindow && availableSendWindowLocked() > 0L) {
                    downloadPausedForWindow = false
                    shouldRearmMuxRead = true
                }
                if (shouldWakeWriter && !windowSignal.isCompleted) {
                    windowSignal.complete(Unit)
                }
            }
            fastRetransmitSeg?.let { writeUnackedSegment(it) }
            if (shouldRearmMuxRead) {
                scheduleMuxRearmRead(this)
            }
        }

        /**
         * Atomically checks available send window and prepares a signal [CompletableDeferred] under [txLock]
         * if waiting is required, eliminating lost-wakeup stalls between window check and await.
         */
        fun prepareWindowWaiterIfNeeded(minRequiredBytes: Long): Pair<Long, CompletableDeferred<Unit>?> {
            synchronized(txLock) {
                val avail = availableSendWindowLocked()
                val diff = seqDiff(serverSeq, clientAckedSeq)
                val inFlight = if (diff > 0) diff.toLong() else 0L
                if (avail >= minRequiredBytes || (inFlight == 0L && avail > 0L)) {
                    return avail to null
                }
                if (windowSignal.isCompleted) {
                    windowSignal = CompletableDeferred()
                }
                return avail to windowSignal
            }
        }

        fun checkRetransmit(nowMs: Long): Boolean {
            var retransmitSeg: UnackedSegment? = null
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
                        if (oldest.retainForEgress()) {
                            retransmitSeg = oldest
                        }
                    }
                }
            }
            if (shouldAbort) {
                sendTcpResetForSession(this)
                close(abortive = true)
                return false
            }
            retransmitSeg?.let { writeUnackedSegment(it) }
            return true
        }

        fun close(abortive: Boolean = false) {
            if (!closedFlag.compareAndSet(false, true)) return
            uploadChannel.close()
            synchronized(txLock) {
                while (unackedSegments.isNotEmpty()) {
                    unackedSegments.removeFirst().releaseFromUnackedQueue()
                }
                if (!windowSignal.isCompleted) {
                    windowSignal.complete(Unit)
                }
            }
            synchronized(rxLock) {
                outOfOrderSegments.clear()
                nioUploadChunks.clear()
                nioHeadOffset = 0
                uploadWriteArmed = false
            }
            readerJob?.cancel()
            writerJob?.cancel()
            runCatching { selectionKey?.cancel() }
            selectionKey = null
            val chanRef = channel
            channel = null
            val sockRef = socket
            socket = null
            if (abortive) {
                runCatching { chanRef?.socket()?.setSoLinger(true, 0) }
                runCatching { sockRef?.setSoLinger(true, 0) }
            }
            runCatching { chanRef?.close() }
            runCatching { sockRef?.close() }
            tcpSessions.remove(key, this)
            if (muxRunning.get()) {
                muxSelector?.wakeup()
            }
        }
    }

    private val hostAddress: InetAddress by lazy { InetAddress.getByName(hostIp) }
    private val tunEgressQueue = ArrayBlockingQueue<TunEgressItem>(2048)
    private val egressRunning = AtomicBoolean(false)
    @Volatile
    private var egressThread: Thread? = null
    private val muxRunning = AtomicBoolean(false)
    @Volatile
    private var muxSelector: Selector? = null
    @Volatile
    private var muxThread: Thread? = null
    private val muxPendingConnect = ConcurrentLinkedQueue<TcpSession>()
    private val muxPendingArmWrite = ConcurrentLinkedQueue<TcpSession>()
    private val muxPendingRearmRead = ConcurrentLinkedQueue<TcpSession>()
    private val sweeperWakeup = Channel<Unit>(capacity = Channel.CONFLATED)
    private val tcpSessions = ConcurrentHashMap<Long, TcpSession>()
    private val dnsCache = BoundedTtlCache<String, CachedDnsReply>(DNS_CACHE_MAX_ENTRIES) { it.expiresAtMs }
    private val dnsInFlight = AtomicInteger(0)
    private val dnsSocketLock = Any()
    private val dnsSendLock = Any()
    @Volatile
    private var persistentDnsSocket: DatagramSocket? = null
    @Volatile
    private var dnsReaderThread: Thread? = null
    private val nextDnsWireId = AtomicInteger(1)
    private val pendingDnsQueries = ConcurrentHashMap<Int, CompletableDeferred<ByteArray?>>()
    private val lastIcmpBurstWindowMs = AtomicLong(0L)
    private val icmpCountInWindow = AtomicInteger(0)

    @Volatile
    private var tunOut: OutputStream? = null

    fun runLoop(scope: CoroutineScope, tunInput: FileInputStream, tunOutput: FileOutputStream) {
        runLoopStreams(scope, tunInput, tunOutput)
    }

    internal fun runLoopStreams(scope: CoroutineScope, tunInput: InputStream, tunOutput: OutputStream) {
        drainAndReleaseRemainingEgressQueue()
        tunOut = tunOutput
        startEgressWriter(tunOutput)
        val muxStarted = if (socksEnabled) startTcpMultiplexer(scope) else false
        val sweeperJob = if (socksEnabled && !muxStarted) {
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

    fun dnsCacheSize(): Int = dnsCache.size()

    fun flushDnsCache(): Int = dnsCache.clear()

    fun stopAllSessions() {
        tcpSessions.values.toList().forEach { it.close() }
        tcpSessions.clear()
        muxPendingConnect.clear()
        muxPendingArmWrite.clear()
        muxPendingRearmRead.clear()
        dnsCache.clear()
        closePersistentDnsSocket()
        stopTcpMultiplexer()
        stopEgressWriter()
        tunOut = null
        sweeperWakeup.trySend(Unit)
    }

    private fun startEgressWriter(out: OutputStream) {
        egressRunning.set(true)
        val thread = Thread({
            try {
                while (egressRunning.get() || tunEgressQueue.isNotEmpty()) {
                    val first = tunEgressQueue.take()
                    if (first.length < 0) break
                    writeAndReleaseEgressItem(out, first)
                    while (true) {
                        val next = tunEgressQueue.poll() ?: break
                        if (next.length < 0) {
                            return@Thread
                        }
                        writeAndReleaseEgressItem(out, next)
                    }
                }
            } catch (_: InterruptedException) {
                // Shutdown signal
            } finally {
                drainAndReleaseRemainingEgressQueue()
            }
        }, "RelayGate-TunEgress").apply {
            isDaemon = true
            start()
        }
        egressThread = thread
    }

    private fun stopEgressWriter() {
        egressRunning.set(false)
        val thread = egressThread
        egressThread = null
        if (thread != null) {
            val sentinel = TunEgressItem(EMPTY_BYTES, -1)
            if (!tunEgressQueue.offer(sentinel)) {
                drainAndReleaseRemainingEgressQueue()
                tunEgressQueue.offer(sentinel)
            }
            if (Thread.currentThread() !== thread) {
                runCatching { thread.join(350L) }
                if (thread.isAlive) {
                    runCatching { thread.interrupt() }
                }
            }
        }
        drainAndReleaseRemainingEgressQueue()
    }

    private fun writeAndReleaseEgressItem(out: OutputStream, item: TunEgressItem) {
        try {
            if (item.length > 0 && tunOut != null) {
                out.write(item.bytes, 0, item.length)
            }
        } catch (_: Exception) {
            // TUN closed
        } finally {
            item.pooledLease?.close()
            item.pooledSegment?.releaseEgressRef()
        }
    }

    private fun drainAndReleaseRemainingEgressQueue() {
        while (true) {
            val leftover = tunEgressQueue.poll() ?: break
            leftover.pooledLease?.close()
            leftover.pooledSegment?.releaseEgressRef()
        }
    }

    private fun enqueueTunEgress(item: TunEgressItem) {
        if (!egressRunning.get() || tunOut == null) {
            item.pooledLease?.close()
            item.pooledSegment?.releaseEgressRef()
            return
        }
        if (!tunEgressQueue.offer(item)) {
            item.pooledLease?.close()
            item.pooledSegment?.releaseEgressRef()
        }
    }

    private fun scheduleMuxArmWrite(session: TcpSession) {
        if (!muxRunning.get()) return
        muxPendingArmWrite.offer(session)
        muxSelector?.wakeup()
    }

    private fun scheduleMuxRearmRead(session: TcpSession) {
        if (!muxRunning.get()) return
        muxPendingRearmRead.offer(session)
        muxSelector?.wakeup()
    }

    private suspend fun runRetransmitAndIdleSweeper() {
        while (tunOut != null) {
            val activeCount = tcpSessions.size
            if (activeCount == 0) {
                // Zero idle CPU wakeups when no TCP tunnels exist; wakes immediately on SYN or teardown
                sweeperWakeup.receive()
                continue
            }
            val anyUnacked = tcpSessions.values.any { !it.isClosed && it.hasUnackedSegments() }
            val sleepMs = computeSweeperDelayMs(activeCount, hasUnackedSegments = anyUnacked)
            if (!anyUnacked) {
                // Keep-alive sockets with nothing unacked only check idle timeout every 2s unless data transmits
                withTimeoutOrNull(sleepMs) { sweeperWakeup.receive() }
            } else {
                delay(sleepMs)
            }
            if (tunOut == null || tcpSessions.isEmpty()) continue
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

        if (!egressRunning.get() || tunOut == null) return
        val lease = RelayBufferPool.borrowPacketBuffer()
        val icmpLen = writeIpv4IcmpPortUnreachableInto(rawPacket, length, lease.array)
        if (icmpLen <= 0) {
            lease.close()
            return
        }
        enqueueTunEgress(TunEgressItem(lease.array, icmpLen, pooledLease = lease))
        onQuicRejected()
    }

    private fun writeTunPacket(packet: ByteArray) {
        if (!egressRunning.get() || tunOut == null) return
        enqueueTunEgress(TunEgressItem(packet, packet.size))
    }

    private fun writeUnackedSegment(segment: UnackedSegment) {
        if (!egressRunning.get() || tunOut == null) {
            segment.releaseEgressRef()
            return
        }
        enqueueTunEgress(
            TunEgressItem(
                bytes = segment.packetBytes,
                length = segment.packetLength,
                pooledSegment = segment
            )
        )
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
        if (!egressRunning.get() || tunOut == null) return
        val lease = RelayBufferPool.borrowPacketBuffer()
        val len = writeIpv4TcpPacketInto(
            out = lease.array,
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
        enqueueTunEgress(TunEgressItem(lease.array, len, pooledLease = lease))
    }

    private fun writeUdpDnsReplyZeroAlloc(
        query: TunUdpDnsPacket,
        dnsResponsePayload: ByteArray,
        dnsResponseLength: Int = dnsResponsePayload.size,
        overrideTxId0: Int = -1,
        overrideTxId1: Int = -1
    ) {
        if (!egressRunning.get() || tunOut == null) return
        if (28 + dnsResponseLength <= 4096) {
            val lease = RelayBufferPool.borrowPacketBuffer()
            val pktLen = writeIpv4UdpReplyPacketInto(
                query = query,
                dnsResponsePayload = dnsResponsePayload,
                dnsResponseLength = dnsResponseLength,
                overrideTxId0 = overrideTxId0,
                overrideTxId1 = overrideTxId1,
                out = lease.array
            )
            if (pktLen > 0) {
                enqueueTunEgress(TunEgressItem(lease.array, pktLen, pooledLease = lease))
            } else {
                lease.close()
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
        if (query.dnsPayload.size < 2) return
        val parsed = DnsPacketParser.parseQuery(query.dnsPayload)
        val cacheKey = parsed?.let { "${it.domain.lowercase()}:${it.qType}" }

        if (cacheKey != null) {
            val cached = dnsCache.get(cacheKey)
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
                dnsCache.removeIfSame(cacheKey, cached)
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

    private fun getOrOpenPersistentDnsSocket(): DatagramSocket {
        persistentDnsSocket?.takeIf { !it.isClosed }?.let { return it }
        synchronized(dnsSocketLock) {
            persistentDnsSocket?.takeIf { !it.isClosed }?.let { return it }
            val sock = DatagramSocket()
            protectDatagram(sock)
            runCatching { sock.receiveBufferSize = 64 * 1024 }
            runCatching { sock.sendBufferSize = 32 * 1024 }
            persistentDnsSocket = sock
            val reader = Thread({
                RelayBufferPool.borrowPacketBuffer().use { pooled ->
                    val recvBuf = pooled.array
                    val inPkt = DatagramPacket(recvBuf, recvBuf.size)
                    while (!sock.isClosed && persistentDnsSocket === sock) {
                        try {
                            inPkt.length = recvBuf.size
                            sock.receive(inPkt)
                            val len = inPkt.length
                            if (len >= 12) {
                                val wireId = ((recvBuf[0].toInt() and 0xFF) shl 8) or (recvBuf[1].toInt() and 0xFF)
                                val waiter = pendingDnsQueries[wireId]
                                if (waiter != null && !waiter.isCompleted) {
                                    waiter.complete(recvBuf.copyOf(len))
                                }
                            }
                        } catch (_: Exception) {
                            if (sock.isClosed || persistentDnsSocket !== sock) break
                        }
                    }
                }
            }, "RelayGate-DnsMux").apply {
                isDaemon = true
                start()
            }
            dnsReaderThread = reader
            return sock
        }
    }

    private fun closePersistentDnsSocket(expected: DatagramSocket? = null) {
        synchronized(dnsSocketLock) {
            val current = persistentDnsSocket
            if (expected != null && current !== expected) return
            persistentDnsSocket = null
            dnsReaderThread = null
            runCatching { current?.close() }
        }
        val iter = pendingDnsQueries.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (!entry.value.isCompleted) {
                entry.value.complete(null)
            }
            iter.remove()
        }
    }

    private fun allocateDnsWireId(waiter: CompletableDeferred<ByteArray?>): Int {
        repeat(64) {
            val id = nextDnsWireId.getAndIncrement() and 0xFFFF
            if (pendingDnsQueries.putIfAbsent(id, waiter) == null) {
                return id
            }
        }
        val fallback = (System.nanoTime().toInt() and 0xFFFF)
        pendingDnsQueries[fallback] = waiter
        return fallback
    }

    private suspend fun forwardDnsToHost(query: TunUdpDnsPacket, cacheKey: String?) {
        if (query.dnsPayload.size < 2) return
        val origTx0 = query.dnsPayload[0].toInt() and 0xFF
        val origTx1 = query.dnsPayload[1].toInt() and 0xFF
        val deferred = CompletableDeferred<ByteArray?>()
        val wireId = allocateDnsWireId(deferred)
        val wireQuery = query.dnsPayload.copyOf().apply {
            this[0] = ((wireId ushr 8) and 0xFF).toByte()
            this[1] = (wireId and 0xFF).toByte()
        }
        try {
            var replyBytes: ByteArray? = null
            for (attempt in 0..1) {
                val sock = runCatching { getOrOpenPersistentDnsSocket() }.getOrNull() ?: break
                val sentOk = runCatching {
                    val outPkt = DatagramPacket(wireQuery, wireQuery.size, hostAddress, hostDnsPort)
                    synchronized(dnsSendLock) {
                        sock.send(outPkt)
                    }
                    true
                }.getOrElse {
                    closePersistentDnsSocket(sock)
                    false
                }
                if (!sentOk) continue
                if (attempt == 0) {
                    onBytesTransferred(wireQuery.size.toLong(), 0L)
                }
                val timeoutMs = if (attempt == 0) DNS_FIRST_TRY_TIMEOUT_MS.toLong() else DNS_RETRY_TIMEOUT_MS.toLong()
                replyBytes = withTimeoutOrNull(timeoutMs) { deferred.await() }
                if (replyBytes != null) break
            }

            if (replyBytes == null || replyBytes.size < 12) {
                onHostConnectError?.invoke()
                return
            }

            replyBytes[0] = origTx0.toByte()
            replyBytes[1] = origTx1.toByte()

            // Cache valid NOERROR replies for 30s in O(1) LRU cache
            val rcode = replyBytes[3].toInt() and 0x0F
            if (cacheKey != null && rcode == 0) {
                dnsCache.put(
                    cacheKey,
                    CachedDnsReply(
                        wireResponse = replyBytes,
                        expiresAtMs = System.currentTimeMillis() + DNS_CACHE_TTL_MS
                    )
                )
            }

            writeUdpDnsReplyZeroAlloc(
                query = query,
                dnsResponsePayload = replyBytes,
                dnsResponseLength = replyBytes.size,
                overrideTxId0 = origTx0,
                overrideTxId1 = origTx1
            )
            onBytesTransferred(0L, replyBytes.size.toLong())
            onDnsForwarded()
        } finally {
            pendingDnsQueries.remove(wireId, deferred)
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
            ).apply {
                useNioMux = muxRunning.get()
            }
            tcpSessions[key] = session
            sweeperWakeup.trySend(Unit)
            if (session.useNioMux) {
                muxPendingConnect.offer(session)
                muxSelector?.wakeup()
            } else {
                scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
                    openSocks5TcpSession(scope, session)
                }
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
            val isPureDupAckCandidate = (payloadLen == 0 && !isFin)
            session.onClientAck(ackNum, scaledWindow, isPureDupAckCandidate)
            if (session.serverFinSent && session.clientHalfClosed &&
                seqDiff(ackNum, session.serverSeq) >= 0
            ) {
                session.close()
                return
            }
        }

        // 2. Process incoming client payload strictly in sequence order (allocates only for new data)
        var shouldSendAck = false
        var shouldWakeMuxWrite = false
        if (payloadLen > 0) {
            shouldSendAck = true
            synchronized(session.rxLock) {
                val diff = seqDiff(seqNum, session.clientNextExpectedSeq)
                when {
                    diff == 0 -> {
                        val payload = packet.copyOfRange(payloadStart, totalIpLen)
                        if (enqueueOrderedUploadLocked(session, payload)) {
                            session.clientNextExpectedSeq =
                                (session.clientNextExpectedSeq + payload.size.toLong()) and 0xFFFFFFFFL
                            drainOutOfOrderSegmentsLocked(session)
                        }
                    }
                    diff < 0 -> {
                        val skip = -diff
                        if (skip < payloadLen) {
                            val freshTail = packet.copyOfRange(payloadStart + skip, totalIpLen)
                            if (enqueueOrderedUploadLocked(session, freshTail)) {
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
                if (session.useNioMux && !session.uploadWriteArmed &&
                    (session.nioUploadChunks.isNotEmpty() || (session.clientHalfClosed && !session.upstreamOutputShutdown))
                ) {
                    session.uploadWriteArmed = true
                    shouldWakeMuxWrite = true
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
                if (session.useNioMux && !session.uploadWriteArmed && session.clientHalfClosed && !session.upstreamOutputShutdown) {
                    session.uploadWriteArmed = true
                    shouldWakeMuxWrite = true
                }
            }
            shouldSendAck = true
        }

        if (shouldWakeMuxWrite) {
            scheduleMuxArmWrite(session)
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

    private fun enqueueOrderedUploadLocked(session: TcpSession, data: ByteArray): Boolean {
        if (session.useNioMux) {
            if (session.nioUploadChunks.size >= UPLOAD_QUEUE_CAPACITY_CHUNKS) {
                return false
            }
            session.nioUploadChunks.addLast(data)
            session.queuedUploadBytes.addAndGet(data.size)
            return true
        }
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
                    if (!enqueueOrderedUploadLocked(session, segData)) break
                    session.outOfOrderSegments.pollFirstEntry()
                    session.clientNextExpectedSeq =
                        (session.clientNextExpectedSeq + segData.size.toLong()) and 0xFFFFFFFFL
                }
                diff < 0 -> {
                    session.outOfOrderSegments.pollFirstEntry()
                    val skip = -diff
                    if (skip < segData.size) {
                        val tail = segData.copyOfRange(skip, segData.size)
                        if (enqueueOrderedUploadLocked(session, tail)) {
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
            if (!session.useNioMux) {
                session.uploadChannel.close()
            }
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

    private fun startTcpMultiplexer(scope: CoroutineScope): Boolean {
        val selector = runCatching { Selector.open() }.getOrNull() ?: return false
        muxSelector = selector
        muxRunning.set(true)
        val thread = Thread({
            runTcpMultiplexerLoop(scope, selector)
        }, "RelayGate-TunMux").apply {
            isDaemon = true
            start()
        }
        muxThread = thread
        return true
    }

    private fun stopTcpMultiplexer() {
        muxRunning.set(false)
        val selector = muxSelector
        muxSelector = null
        val thread = muxThread
        muxThread = null
        selector?.wakeup()
        if (thread != null && Thread.currentThread() !== thread) {
            runCatching { thread.join(350L) }
        }
        runCatching { selector?.close() }
    }

    private fun runTcpMultiplexerLoop(scope: CoroutineScope, selector: Selector) {
        val readDirectBuf = ByteBuffer.allocateDirect(64 * 1024)
        val writeDirectBuf = ByteBuffer.allocateDirect(64 * 1024)
        val burstSegments = ArrayList<UnackedSegment>(48)
        var lastSweepMs = System.currentTimeMillis()

        try {
            while (muxRunning.get() && scope.isActive) {
                drainMuxPendingConnects(scope, selector)
                drainMuxPendingInterestUpdates()

                val hasSessions = tcpSessions.isNotEmpty()
                val timeoutMs = if (!hasSessions) {
                    0L
                } else {
                    val anyUrgent = tcpSessions.values.any {
                        !it.isClosed && (it.muxState != MuxState.ESTABLISHED || it.finSentNano != 0L || it.hasUnackedSegments())
                    }
                    if (anyUrgent) 100L else SWEEPER_IDLE_INTERVAL_MS
                }

                selector.select(timeoutMs)
                if (!muxRunning.get()) break

                drainMuxPendingConnects(scope, selector)
                drainMuxPendingInterestUpdates()

                val nowMs = System.currentTimeMillis()
                val nowNano = System.nanoTime()
                val iter = selector.selectedKeys().iterator()
                while (iter.hasNext()) {
                    val key = iter.next()
                    iter.remove()
                    val session = key.attachment() as? TcpSession ?: continue
                    if (session.isClosed || !key.isValid) {
                        runCatching { key.cancel() }
                        continue
                    }
                    try {
                        when (session.muxState) {
                            MuxState.CONNECTING -> {
                                if (key.isConnectable) {
                                    handleMuxFinishConnect(session, key, nowMs)
                                }
                            }
                            MuxState.SOCKS_WRITING -> {
                                if (key.isWritable) {
                                    handleMuxSocksWrite(session, key)
                                }
                            }
                            MuxState.SOCKS_READING -> {
                                if (key.isReadable) {
                                    handleMuxSocksRead(session, key, nowMs)
                                }
                            }
                            MuxState.ESTABLISHED -> {
                                if (key.isValid && key.isWritable) {
                                    handleMuxEstablishedWrite(session, key, writeDirectBuf, nowMs)
                                }
                                if (key.isValid && key.isReadable && !session.isClosed) {
                                    handleMuxEstablishedRead(session, key, readDirectBuf, burstSegments, nowMs, nowNano)
                                }
                            }
                            MuxState.FALLBACK_BLOCKING -> Unit
                        }
                    } catch (err: Exception) {
                        handleMuxSessionError(session, err)
                    }
                }

                if (hasSessions && nowMs - lastSweepMs >= 100L) {
                    lastSweepMs = nowMs
                    sweepMuxSessions(nowMs, nowNano)
                }
            }
        } catch (_: Exception) {
            // Selector closed on shutdown
        } finally {
            runCatching { selector.close() }
        }
    }

    private fun drainMuxPendingConnects(scope: CoroutineScope, selector: Selector) {
        while (true) {
            val session = muxPendingConnect.poll() ?: break
            if (session.isClosed) continue
            try {
                val ch = SocketChannel.open()
                val sock = ch.socket()
                if (!protectSocket(sock)) {
                    runCatching { ch.close() }
                    fallbackSessionToBlocking(scope, session)
                    continue
                }
                if (session.isClosed) {
                    runCatching { ch.close() }
                    continue
                }
                ch.configureBlocking(false)
                SocketRelayEngine.tuneSocket(sock, idleTimeoutMs = 5_000)
                session.channel = ch
                session.connectStartNano = System.nanoTime()

                val handshakeBuf = ByteArray(13)
                handshakeBuf[0] = 0x05
                handshakeBuf[1] = 0x01
                handshakeBuf[2] = 0x00
                handshakeBuf[3] = 0x05
                handshakeBuf[4] = 0x01 // CONNECT
                handshakeBuf[5] = 0x00
                handshakeBuf[6] = 0x01 // IPv4
                System.arraycopy(session.remoteIp, 0, handshakeBuf, 7, 4)
                handshakeBuf[11] = ((session.remotePort ushr 8) and 0xFF).toByte()
                handshakeBuf[12] = (session.remotePort and 0xFF).toByte()
                session.socksWriteBuf = ByteBuffer.wrap(handshakeBuf)
                session.socksReplyBuf = ByteArray(32)
                session.socksReplyRead = 0
                session.socksBindExpectedTotal = -1

                val connected = ch.connect(InetSocketAddress(hostAddress, hostSocksPort))
                if (connected) {
                    session.muxState = MuxState.SOCKS_WRITING
                    val key = ch.register(selector, SelectionKey.OP_WRITE, session)
                    session.selectionKey = key
                    handleMuxSocksWrite(session, key)
                } else {
                    session.muxState = MuxState.CONNECTING
                    session.selectionKey = ch.register(selector, SelectionKey.OP_CONNECT, session)
                }
            } catch (err: Exception) {
                if (err is java.net.ConnectException ||
                    err is java.net.NoRouteToHostException ||
                    err is java.net.SocketTimeoutException
                ) {
                    handleMuxSessionError(session, err)
                } else {
                    fallbackSessionToBlocking(scope, session)
                }
            }
        }
    }

    private fun fallbackSessionToBlocking(scope: CoroutineScope, session: TcpSession) {
        if (session.isClosed) return
        synchronized(session.rxLock) {
            session.muxState = MuxState.FALLBACK_BLOCKING
            session.useNioMux = false
            while (session.nioUploadChunks.isNotEmpty()) {
                val chunk = session.nioUploadChunks.removeFirst()
                val slice = if (session.nioHeadOffset > 0 && session.nioHeadOffset < chunk.size) {
                    chunk.copyOfRange(session.nioHeadOffset, chunk.size)
                } else {
                    chunk
                }
                session.nioHeadOffset = 0
                session.uploadChannel.trySend(slice)
            }
            if (session.clientHalfClosed) {
                session.uploadChannel.close()
            }
        }
        scope.launch(ProxyConcurrencyPools.controlPlaneDispatcher) {
            openSocks5TcpSession(scope, session)
        }
    }

    private fun drainMuxPendingInterestUpdates() {
        while (true) {
            val session = muxPendingArmWrite.poll() ?: break
            val key = session.selectionKey
            if (!session.isClosed && key != null && key.isValid && session.muxState == MuxState.ESTABLISHED) {
                key.interestOps(key.interestOps() or SelectionKey.OP_WRITE)
            }
        }
        while (true) {
            val session = muxPendingRearmRead.poll() ?: break
            val key = session.selectionKey
            if (!session.isClosed && key != null && key.isValid &&
                session.muxState == MuxState.ESTABLISHED && !session.upstreamInputClosed
            ) {
                key.interestOps(key.interestOps() or SelectionKey.OP_READ)
            }
        }
    }

    private fun handleMuxFinishConnect(session: TcpSession, key: SelectionKey, nowMs: Long) {
        val ch = session.channel ?: return
        if (!ch.finishConnect()) return
        session.lastActivityMs = nowMs
        session.muxState = MuxState.SOCKS_WRITING
        key.interestOps(SelectionKey.OP_WRITE)
        handleMuxSocksWrite(session, key)
    }

    private fun handleMuxSocksWrite(session: TcpSession, key: SelectionKey) {
        val ch = session.channel ?: return
        val writeBuf = session.socksWriteBuf ?: return
        ch.write(writeBuf)
        if (!writeBuf.hasRemaining()) {
            session.socksWriteBuf = null
            session.muxState = MuxState.SOCKS_READING
            key.interestOps(SelectionKey.OP_READ)
        }
    }

    private fun handleMuxSocksRead(session: TcpSession, key: SelectionKey, nowMs: Long) {
        val ch = session.channel ?: return
        val replyBuf = session.socksReplyBuf ?: return
        val readWrap = ByteBuffer.wrap(replyBuf, session.socksReplyRead, replyBuf.size - session.socksReplyRead)
        val n = ch.read(readWrap)
        if (n < 0) {
            throw IllegalStateException("SOCKS5 handshake EOF")
        }
        if (n == 0) return
        session.socksReplyRead += n
        val total = session.socksReplyRead

        if (total >= 2 && (replyBuf[0] != 0x05.toByte() || replyBuf[1] != 0x00.toByte())) {
            throw IllegalStateException("SOCKS5 greeting rejected by Host")
        }
        if (total < 6) return
        if (replyBuf[2] != 0x05.toByte() || replyBuf[3] != 0x00.toByte()) {
            throw IllegalStateException("SOCKS5 connect failed")
        }

        if (session.socksBindExpectedTotal < 0) {
            val atyp = replyBuf[5].toInt() and 0xFF
            session.socksBindExpectedTotal = when (atyp) {
                0x01 -> 6 + 4 + 2
                0x03 -> {
                    if (total < 7) return
                    val dLen = replyBuf[6].toInt() and 0xFF
                    6 + 1 + dLen + 2
                }
                0x04 -> 6 + 16 + 2
                else -> 6 + 6
            }
            if (session.socksBindExpectedTotal > replyBuf.size) {
                session.socksReplyBuf = replyBuf.copyOf(session.socksBindExpectedTotal)
            }
        }
        val expected = session.socksBindExpectedTotal
        if (expected < 0 || total < expected) return

        // Handshake succeeded: transition directly into multiplexed zero-copy ESTABLISHED data plane
        session.socksReplyBuf = null
        session.lastActivityMs = nowMs
        session.serverSeq = (session.initialServerSeq + 1L) and 0xFFFFFFFFL
        session.clientAckedSeq = session.serverSeq
        session.synAckSent = true
        session.muxState = MuxState.ESTABLISHED
        onTcpStreamOpened()
        sendSynAckForSession(session)

        val needWrite = synchronized(session.rxLock) {
            val hasUpload = session.nioUploadChunks.isNotEmpty() ||
                (session.clientHalfClosed && !session.upstreamOutputShutdown)
            session.uploadWriteArmed = hasUpload
            hasUpload
        }
        var ops = SelectionKey.OP_READ
        if (needWrite) ops = ops or SelectionKey.OP_WRITE
        key.interestOps(ops)

        // If any leftover pipelined payload followed the SOCKS5 reply? RFC 1928 reply ends cleanly at `expected`.
        // Still drain immediately if upload chunks arrived while handshaking.
        if (needWrite) {
            session.selectionKey?.let {
                if (it.isValid) {
                    // Ready on next selector write readiness
                }
            }
        }
    }

    private fun handleMuxEstablishedWrite(
        session: TcpSession,
        key: SelectionKey,
        writeDirectBuf: ByteBuffer,
        nowMs: Long
    ) {
        val ch = session.channel ?: return
        writeDirectBuf.clear()
        var copiedTotal = 0
        var shouldShutdownOut = false
        synchronized(session.rxLock) {
            if (session.nioUploadChunks.isNotEmpty()) {
                var head = true
                val iter = session.nioUploadChunks.iterator()
                while (iter.hasNext() && writeDirectBuf.hasRemaining()) {
                    val chunk = iter.next()
                    val off = if (head) session.nioHeadOffset else 0
                    head = false
                    val avail = chunk.size - off
                    if (avail <= 0) continue
                    val toCopy = avail.coerceAtMost(writeDirectBuf.remaining())
                    writeDirectBuf.put(chunk, off, toCopy)
                    copiedTotal += toCopy
                }
            } else if (session.clientHalfClosed && !session.upstreamOutputShutdown) {
                shouldShutdownOut = true
            }
        }

        if (copiedTotal > 0) {
            writeDirectBuf.flip()
            val written = ch.write(writeDirectBuf)
            if (written > 0) {
                var needShutdownNow = false
                val disarmWrite: Boolean
                synchronized(session.rxLock) {
                    var remToConsume = written
                    while (remToConsume > 0 && session.nioUploadChunks.isNotEmpty()) {
                        val first = session.nioUploadChunks.peekFirst() ?: break
                        val availInFirst = first.size - session.nioHeadOffset
                        if (remToConsume >= availInFirst) {
                            remToConsume -= availInFirst
                            session.nioUploadChunks.removeFirst()
                            session.nioHeadOffset = 0
                        } else {
                            session.nioHeadOffset += remToConsume
                            remToConsume = 0
                        }
                    }
                    needShutdownNow = session.nioUploadChunks.isEmpty() &&
                        session.clientHalfClosed &&
                        !session.upstreamOutputShutdown
                    disarmWrite = session.nioUploadChunks.isEmpty() && !needShutdownNow
                    if (disarmWrite) {
                        session.uploadWriteArmed = false
                    }
                }
                val remaining = session.queuedUploadBytes.addAndGet(-written).coerceAtLeast(0)
                session.lastActivityMs = nowMs
                onBytesTransferred(written.toLong(), 0L)
                if (session.advertisedZeroWindow && remaining < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                    sendWindowUpdateAck(session)
                }
                if (needShutdownNow) {
                    runCatching { if (ch.isOpen) ch.shutdownOutput() }
                    synchronized(session.rxLock) {
                        session.upstreamOutputShutdown = true
                        session.uploadWriteArmed = false
                    }
                    key.interestOps(key.interestOps() and SelectionKey.OP_WRITE.inv())
                } else if (disarmWrite) {
                    key.interestOps(key.interestOps() and SelectionKey.OP_WRITE.inv())
                }
            }
            return
        }

        if (shouldShutdownOut) {
            runCatching { if (ch.isOpen) ch.shutdownOutput() }
            synchronized(session.rxLock) {
                session.upstreamOutputShutdown = true
                session.uploadWriteArmed = false
            }
            key.interestOps(key.interestOps() and SelectionKey.OP_WRITE.inv())
        } else {
            val disarm = synchronized(session.rxLock) {
                if (session.nioUploadChunks.isEmpty() && !(session.clientHalfClosed && !session.upstreamOutputShutdown)) {
                    session.uploadWriteArmed = false
                    true
                } else {
                    false
                }
            }
            if (disarm) {
                key.interestOps(key.interestOps() and SelectionKey.OP_WRITE.inv())
            }
        }
    }

    private fun handleMuxEstablishedRead(
        session: TcpSession,
        key: SelectionKey,
        readDirectBuf: ByteBuffer,
        burstSegments: ArrayList<UnackedSegment>,
        nowMs: Long,
        nowNano: Long
    ) {
        val ch = session.channel ?: return
        val availWindow = synchronized(session.txLock) {
            val avail = session.availableSendWindowLocked()
            if (avail <= 0L) {
                session.downloadPausedForWindow = true
            }
            avail
        }
        if (availWindow <= 0L) {
            key.interestOps(key.interestOps() and SelectionKey.OP_READ.inv())
            return
        }

        val readCap = if (session.totalDownBytes >= BULK_PROMOTION_THRESHOLD_BYTES) {
            64 * 1024
        } else {
            16 * 1024
        }
        val maxReadBytes = availWindow.coerceAtMost(readCap.toLong()).toInt()
        if (maxReadBytes <= 0) return

        readDirectBuf.clear()
        readDirectBuf.limit(maxReadBytes)
        val n = ch.read(readDirectBuf)
        if (n < 0) {
            session.upstreamInputClosed = true
            key.interestOps(key.interestOps() and SelectionKey.OP_READ.inv())
            sendServerFinForSession(session, nowMs, nowNano)
            return
        }
        if (n == 0) return

        readDirectBuf.flip()
        session.lastActivityMs = nowMs
        session.totalDownBytes += n.toLong()
        onBytesTransferred(0L, n.toLong())

        burstSegments.clear()
        var segSeq = session.serverSeq
        val rcvWin = session.advertisedReceiveWindow()
        val clientAckSnapshot = session.clientNextExpectedSeq
        var offset = 0
        while (offset < n && !session.isClosed) {
            val chunkLen = (n - offset).coerceAtMost(session.effectiveMss)
            val isLastInRead = (offset + chunkLen) >= n
            val lease = RelayBufferPool.borrowPacketBuffer()
            val pktLen = writeIpv4TcpPacketFromByteBuffer(
                out = lease.array,
                srcIp = session.remoteIp,
                dstIp = session.clientIp,
                srcPort = session.remotePort,
                dstPort = session.clientPort,
                seqNum = segSeq,
                ackNum = clientAckSnapshot,
                flags = if (isLastInRead) (TCP_ACK or TCP_PSH) else TCP_ACK,
                payloadBuf = readDirectBuf,
                payloadOffset = offset,
                payloadLength = chunkLen,
                windowSize = rcvWin
            )
            burstSegments.add(
                UnackedSegment(
                    seqStart = segSeq,
                    payloadLen = chunkLen,
                    packetBytes = lease.array,
                    lastSentMs = nowMs,
                    packetLength = pktLen,
                    pooledLease = lease
                )
            )
            segSeq = (segSeq + chunkLen.toLong()) and 0xFFFFFFFFL
            offset += chunkLen
        }
        if (burstSegments.isNotEmpty()) {
            session.recordSentSegmentBatch(burstSegments)
            for (i in 0 until burstSegments.size) {
                val seg = burstSegments[i]
                if (seg.retainForEgress()) {
                    writeUnackedSegment(seg)
                }
            }
            burstSegments.clear()
        }

        // If receive window got exhausted by this burst, proactively pause OP_READ under txLock
        val windowRemaining = synchronized(session.txLock) {
            val rem = session.availableSendWindowLocked()
            if (rem <= 0L) {
                session.downloadPausedForWindow = true
            }
            rem
        }
        if (windowRemaining <= 0L && key.isValid) {
            key.interestOps(key.interestOps() and SelectionKey.OP_READ.inv())
        }
    }

    private fun sendServerFinForSession(session: TcpSession, nowMs: Long, nowNano: Long) {
        if (session.isClosed || session.serverFinSent) return
        val finSeq = synchronized(session.txLock) {
            if (session.isClosed || session.serverFinSent) return
            val seq = session.serverSeq
            session.serverFinSent = true
            session.serverSeq = (seq + 1L) and 0xFFFFFFFFL
            seq
        }
        val lease = RelayBufferPool.borrowPacketBuffer()
        val finLen = writeIpv4TcpPacketInto(
            out = lease.array,
            srcIp = session.remoteIp,
            dstIp = session.clientIp,
            srcPort = session.remotePort,
            dstPort = session.clientPort,
            seqNum = finSeq,
            ackNum = session.clientNextExpectedSeq,
            flags = TCP_FIN or TCP_ACK,
            windowSize = session.advertisedReceiveWindow()
        )
        val finSeg = UnackedSegment(
            seqStart = finSeq,
            payloadLen = 1,
            packetBytes = lease.array,
            lastSentMs = nowMs,
            packetLength = finLen,
            pooledLease = lease
        )
        synchronized(session.txLock) {
            if (!session.isClosed) {
                session.unackedSegments.addLast(finSeg)
            } else {
                finSeg.releaseFromUnackedQueue()
                return
            }
        }
        session.finSentNano = nowNano
        if (finSeg.retainForEgress()) {
            writeUnackedSegment(finSeg)
        }
    }

    private fun handleMuxSessionError(session: TcpSession, err: Exception) {
        if (!session.synAckSent &&
            (err is java.net.ConnectException ||
                err is java.net.NoRouteToHostException ||
                err is java.net.SocketTimeoutException)
        ) {
            onHostConnectError?.invoke()
        }
        if (!session.isClosed) {
            sendTcpResetForSession(session)
        }
        session.close(abortive = true)
    }

    private fun sweepMuxSessions(nowMs: Long, nowNano: Long) {
        for (session in tcpSessions.values) {
            if (session.isClosed) continue
            if (session.muxState != MuxState.ESTABLISHED && session.muxState != MuxState.FALLBACK_BLOCKING) {
                if (nowNano - session.connectStartNano >= 5_000_000_000L) {
                    if (!session.synAckSent) {
                        onHostConnectError?.invoke()
                    }
                    sendTcpResetForSession(session)
                    session.close(abortive = true)
                }
                continue
            }
            if (nowMs - session.lastActivityMs > SESSION_IDLE_TIMEOUT_MS) {
                sendTcpResetForSession(session)
                session.close(abortive = true)
                continue
            }
            if (session.serverFinSent && session.clientHalfClosed && session.finSentNano != 0L &&
                (nowNano - session.finSentNano) >= 250_000_000L
            ) {
                session.close()
                continue
            }
            session.checkRetransmit(nowMs)
        }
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

            // Pipeline RFC 1928 No-Auth Greeting (3 bytes) + CONNECT IPv4 (10 bytes) in one write to save 1 Wi-Fi RTT
            handshakeBuf[0] = 0x05
            handshakeBuf[1] = 0x01
            handshakeBuf[2] = 0x00
            handshakeBuf[3] = 0x05
            handshakeBuf[4] = 0x01 // CONNECT
            handshakeBuf[5] = 0x00
            handshakeBuf[6] = 0x01 // IPv4
            System.arraycopy(session.remoteIp, 0, handshakeBuf, 7, 4)
            handshakeBuf[11] = ((session.remotePort ushr 8) and 0xFF).toByte()
            handshakeBuf[12] = (session.remotePort and 0xFF).toByte()
            out.write(handshakeBuf, 0, 13)
            out.flush()

            if (!readFully(inp, handshakeBuf, 2) || handshakeBuf[0] != 0x05.toByte() || handshakeBuf[1] != 0x00.toByte()) {
                throw IllegalStateException("SOCKS5 greeting rejected by Host")
            }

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

            // 1. Dedicated ordered upload writer coroutine on relay data pool with coalesced batch writes
            session.writerJob = scope.launch(ProxyConcurrencyPools.relayDataDispatcher) {
                val batchLease = RelayBufferPool.borrowBulkBuffer()
                val batchBuf = batchLease.array
                try {
                    for (firstChunk in session.uploadChannel) {
                        if (firstChunk.size > batchBuf.size) {
                            out.write(firstChunk)
                            val remaining = session.queuedUploadBytes.addAndGet(-firstChunk.size).coerceAtLeast(0)
                            session.lastActivityMs = System.currentTimeMillis()
                            onBytesTransferred(firstChunk.size.toLong(), 0L)
                            if (session.advertisedZeroWindow && remaining < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                                sendWindowUpdateAck(session)
                            }
                            continue
                        }

                        System.arraycopy(firstChunk, 0, batchBuf, 0, firstChunk.size)
                        var totalLen = firstChunk.size
                        while (totalLen < batchBuf.size) {
                            val next = session.uploadChannel.tryReceive().getOrNull() ?: break
                            if (totalLen + next.size <= batchBuf.size) {
                                System.arraycopy(next, 0, batchBuf, totalLen, next.size)
                                totalLen += next.size
                            } else {
                                out.write(batchBuf, 0, totalLen)
                                val rem1 = session.queuedUploadBytes.addAndGet(-totalLen).coerceAtLeast(0)
                                onBytesTransferred(totalLen.toLong(), 0L)
                                if (session.advertisedZeroWindow && rem1 < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                                    sendWindowUpdateAck(session)
                                }
                                totalLen = 0
                                if (next.size <= batchBuf.size) {
                                    System.arraycopy(next, 0, batchBuf, 0, next.size)
                                    totalLen = next.size
                                } else {
                                    out.write(next)
                                    val rem2 = session.queuedUploadBytes.addAndGet(-next.size).coerceAtLeast(0)
                                    onBytesTransferred(next.size.toLong(), 0L)
                                    if (session.advertisedZeroWindow && rem2 < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                                        sendWindowUpdateAck(session)
                                    }
                                }
                            }
                        }
                        if (totalLen > 0) {
                            out.write(batchBuf, 0, totalLen)
                            val remaining = session.queuedUploadBytes.addAndGet(-totalLen).coerceAtLeast(0)
                            onBytesTransferred(totalLen.toLong(), 0L)
                            if (session.advertisedZeroWindow && remaining < UPLOAD_QUEUE_SOFT_LIMIT_BYTES / 2) {
                                sendWindowUpdateAck(session)
                            }
                        }
                        session.lastActivityMs = System.currentTimeMillis()
                    }
                    // Client finished uploading cleanly -> half-close upstream output only!
                    runCatching { out.flush() }
                    runCatching { if (!sock.isClosed) sock.shutdownOutput() }
                } catch (_: Exception) {
                    if (!session.isClosed) {
                        sendTcpResetForSession(session)
                        session.close()
                    }
                } finally {
                    batchLease.close()
                }
            }

            // 2. Flow-controlled, adaptive pooled-slab download reader coroutine on relay data pool
            session.readerJob = scope.launch(ProxyConcurrencyPools.relayDataDispatcher) {
                var activeLease = RelayBufferPool.borrowRelayBuffer()
                var totalDownBytes = 0L
                val burstSegments = ArrayList<UnackedSegment>(48)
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

                        val nowMs = System.currentTimeMillis()
                        session.lastActivityMs = nowMs
                        totalDownBytes += n.toLong()
                        onBytesTransferred(0L, n.toLong())

                        var offset = 0
                        while (offset < n && !session.isClosed) {
                            val remaining = n - offset
                            val minNeeded = minOf(remaining, session.effectiveMss).toLong()
                            var availWindow = 0L
                            while (!session.isClosed) {
                                val (avail, waiter) = session.prepareWindowWaiterIfNeeded(minNeeded)
                                availWindow = avail
                                if (waiter == null) break
                                withTimeoutOrNull(120L) { waiter.await() }
                            }
                            if (session.isClosed) break

                            burstSegments.clear()
                            var segSeq = session.serverSeq
                            val rcvWin = session.advertisedReceiveWindow()
                            val clientAckSnapshot = session.clientNextExpectedSeq
                            while (offset < n && !session.isClosed && availWindow > 0L) {
                                val maxForWin = availWindow.coerceAtMost(session.effectiveMss.toLong()).toInt()
                                val chunkLen = (n - offset).coerceAtMost(maxForWin)
                                if (chunkLen <= 0) break
                                val isLastInRead = (offset + chunkLen) >= n
                                val dataPkt = buildIpv4TcpPacket(
                                    srcIp = session.remoteIp,
                                    dstIp = session.clientIp,
                                    srcPort = session.remotePort,
                                    dstPort = session.clientPort,
                                    seqNum = segSeq,
                                    ackNum = clientAckSnapshot,
                                    flags = if (isLastInRead) (TCP_ACK or TCP_PSH) else TCP_ACK,
                                    payload = readBuf,
                                    payloadOffset = offset,
                                    payloadLength = chunkLen,
                                    windowSize = rcvWin
                                )
                                burstSegments.add(
                                    UnackedSegment(
                                        seqStart = segSeq,
                                        payloadLen = chunkLen,
                                        packetBytes = dataPkt,
                                        lastSentMs = nowMs
                                    )
                                )
                                segSeq = (segSeq + chunkLen.toLong()) and 0xFFFFFFFFL
                                offset += chunkLen
                                availWindow -= chunkLen.toLong()
                            }
                            if (burstSegments.isNotEmpty()) {
                                session.recordSentSegmentBatch(burstSegments)
                                for (i in 0 until burstSegments.size) {
                                    writeTunPacket(burstSegments[i].packetBytes)
                                }
                                burstSegments.clear()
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
                        var finWasEmpty = false
                        synchronized(session.txLock) {
                            if (!session.isClosed) {
                                finWasEmpty = session.unackedSegments.isEmpty()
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
                        if (finWasEmpty) {
                            sweeperWakeup.trySend(Unit)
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
        } catch (err: Exception) {
            if (!session.synAckSent &&
                (err is java.net.ConnectException ||
                    err is java.net.NoRouteToHostException ||
                    err is java.net.SocketTimeoutException)
            ) {
                onHostConnectError?.invoke()
            }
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

    private fun sendWindowUpdateAck(session: TcpSession) {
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
