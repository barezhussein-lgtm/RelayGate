package com.example

import com.example.model.GatewayConfig
import com.example.model.InterfaceKind
import com.example.network.DnsPacketParser
import com.example.network.DohResolver
import com.example.network.HostBeaconBroadcaster
import com.example.network.HttpHttpsProxyServer
import com.example.network.NetworkMonitor
import com.example.network.ProxySecurityGuard
import com.example.network.RelayHostDiscovery
import com.example.network.TunPacketRelay
import com.example.network.WifiDirectHotspotManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class NonRootHotspotUnitTest {

    @Test
    fun networkMonitorClassifiesModernAndroidHotspotsAndWifiDirect() {
        // Wi-Fi Direct Group Owner
        assertEquals(
            InterfaceKind.HOTSPOT,
            NetworkMonitor.classifyInterface("p2p-wlan0-0", "192.168.49.1", "wlan0")
        )
        assertEquals(
            InterfaceKind.HOTSPOT,
            NetworkMonitor.classifyInterface("p2p0", "192.168.49.1", null)
        )
        // Modern Android 11-16 randomized SoftAP subnets on ap_br / secondary wlan1 / swlan0
        assertEquals(
            InterfaceKind.HOTSPOT,
            NetworkMonitor.classifyInterface("ap_br_wlan2", "192.168.187.1", "wlan0")
        )
        assertEquals(
            InterfaceKind.HOTSPOT,
            NetworkMonitor.classifyInterface("wlan1", "192.168.214.1", "wlan0")
        )
        assertEquals(
            InterfaceKind.HOTSPOT,
            NetworkMonitor.classifyInterface("swlan0", "192.168.172.1", "wlan0")
        )
        // Upstream Wi-Fi client remains WIFI
        assertEquals(
            InterfaceKind.WIFI,
            NetworkMonitor.classifyInterface("wlan0", "192.168.1.42", "wlan0")
        )
    }

    @Test
    fun privateLanIpv4ValidationBlocksPublicLoopbackAndLinkLocal() {
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("192.168.49.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("192.168.214.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("10.0.0.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("172.16.4.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("172.31.255.1"))

        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("8.8.8.8"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("1.1.1.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("127.0.0.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("169.254.169.254"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("172.32.0.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("not-an-ip"))
    }

    @Test
    fun wifiJoinQrEscapesSpecialCharactersSafely() {
        val payload = ProxySecurityGuard.buildWifiJoinQrPayload(
            ssid = "DIRECT-RG-My;Net:1",
            passphrase = """Pass,word\"123"""
        )
        assertEquals(
            """WIFI:T:WPA;S:DIRECT-RG-My\;Net\:1;P:Pass\,word\\\"123;;""",
            payload
        )
        assertEquals("DIRECT-RG-RelayGate", WifiDirectHotspotManager.buildSafeSsid("Relay Gate!@#"))
    }

    @Test
    fun beaconPayloadRoundTripsAndRejectsSpoofedPublicIp() {
        val cfg = GatewayConfig(httpPort = 8080, socksPort = 1080, dnsPort = 5353)
        val payload = HostBeaconBroadcaster.buildBeaconPayload("192.168.49.1", cfg, vpnActive = true)
        val parsed = RelayHostDiscovery.parseBeaconPacket(payload)
        assertNotNull(parsed)
        assertEquals("192.168.49.1", parsed!!.hostIp)
        assertEquals(8080, parsed.httpPort)
        assertEquals(1080, parsed.socksPort)
        assertEquals(5353, parsed.dnsPort)
        assertTrue(parsed.vpnActive)

        // Spoofed public IP without private sender fallback must be rejected
        val spoofed = """{"service":"RelayGate","v":1,"ip":"8.8.8.8","http":8080,"socks":1080,"dns":5353,"vpn":true}"""
        assertNull(RelayHostDiscovery.parseBeaconPacket(spoofed, senderIpFallback = "8.8.8.8"))
    }

    @Test
    fun publicIpv4RoutesCoverInternetAndExcludeAllPrivateLanSubnets() {
        val routes = TunPacketRelay.buildPublicIpv4RoutesExcludingPrivateLan()
        assertTrue(routes.isNotEmpty())

        fun matchesAnyRoute(ip: String): Boolean {
            val ipInt = ipv4ToInt(ip)
            return routes.any { (prefix, maskLen) ->
                val prefixInt = ipv4ToInt(prefix)
                val mask = if (maskLen == 0) 0 else (-1 shl (32 - maskLen))
                (ipInt and mask) == (prefixInt and mask)
            }
        }

        // Public internet must be routed into TUN
        assertTrue(matchesAnyRoute("1.1.1.1"))
        assertTrue(matchesAnyRoute("8.8.8.8"))
        assertTrue(matchesAnyRoute("142.250.190.46"))
        assertTrue(matchesAnyRoute("172.32.1.1"))
        assertTrue(matchesAnyRoute("192.169.1.1"))

        // Private LAN, loopback, link-local, and multicast MUST be excluded to prevent VPN loops
        assertFalse(matchesAnyRoute("192.168.49.1"))
        assertFalse(matchesAnyRoute("192.168.43.1"))
        assertFalse(matchesAnyRoute("192.168.187.1"))
        assertFalse(matchesAnyRoute("10.0.0.1"))
        assertFalse(matchesAnyRoute("10.215.173.1"))
        assertFalse(matchesAnyRoute("172.16.0.1"))
        assertFalse(matchesAnyRoute("172.31.255.254"))
        assertFalse(matchesAnyRoute("127.0.0.1"))
        assertFalse(matchesAnyRoute("169.254.169.254"))
        assertFalse(matchesAnyRoute("224.0.0.251"))
    }

    @Test
    fun tunPacketRelayParsesDnsQueryAndBuildsValidChecksummedReply() {
        val dnsQuery = DnsPacketParser.buildQueryPacket("example.com", DnsPacketParser.TYPE_A)
        val clientIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val dnsIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 2)
        val ipHeaderLen = 20
        val udpLen = 8 + dnsQuery.size
        val rawPkt = ByteArray(ipHeaderLen + udpLen)

        // Build raw IPv4/UDP :53 query packet
        rawPkt[0] = 0x45
        rawPkt[2] = (((ipHeaderLen + udpLen) ushr 8) and 0xFF).toByte()
        rawPkt[3] = ((ipHeaderLen + udpLen) and 0xFF).toByte()
        rawPkt[8] = 64
        rawPkt[9] = TunPacketRelay.PROTOCOL_UDP.toByte()
        System.arraycopy(clientIp, 0, rawPkt, 12, 4)
        System.arraycopy(dnsIp, 0, rawPkt, 16, 4)
        // srcPort = 51234, dstPort = 53
        rawPkt[20] = ((51234 ushr 8) and 0xFF).toByte()
        rawPkt[21] = (51234 and 0xFF).toByte()
        rawPkt[22] = 0
        rawPkt[23] = 53
        rawPkt[24] = ((udpLen ushr 8) and 0xFF).toByte()
        rawPkt[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(dnsQuery, 0, rawPkt, 28, dnsQuery.size)

        val parsed = TunPacketRelay.parseIpv4UdpDnsQuery(rawPkt, rawPkt.size)
        assertNotNull(parsed)
        assertEquals(51234, parsed!!.srcPort)
        assertEquals(53, parsed.dstPort)
        assertEquals(dnsQuery.size, parsed.dnsPayload.size)

        val dnsReply = DnsPacketParser.buildLocalARecordResponse(dnsQuery, "93.184.216.34")
        assertNotNull(dnsReply)

        val tunReply = TunPacketRelay.buildIpv4UdpReplyPacket(parsed, dnsReply!!)
        assertEquals(20 + 8 + dnsReply.size, tunReply.size)
        // Verify swapped src/dst IP
        assertEquals(10, tunReply[12].toInt() and 0xFF)
        assertEquals(2, tunReply[15].toInt() and 0xFF)
        assertEquals(1, tunReply[19].toInt() and 0xFF)
        // Verify swapped src/dst ports (src=53, dst=51234)
        val replySrcPort = ((tunReply[20].toInt() and 0xFF) shl 8) or (tunReply[21].toInt() and 0xFF)
        val replyDstPort = ((tunReply[22].toInt() and 0xFF) shl 8) or (tunReply[23].toInt() and 0xFF)
        assertEquals(53, replySrcPort)
        assertEquals(51234, replyDstPort)
        // Verify IPv4 header checksum validates cleanly
        val headerChecksum = ((tunReply[10].toInt() and 0xFF) shl 8) or (tunReply[11].toInt() and 0xFF)
        assertEquals(TunPacketRelay.computeIpHeaderChecksum(tunReply, 0, 20), headerChecksum)
    }

    @Test
    fun relayHostDiscoveryVerifiesLiveHttpStatusWithVpnFlag() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val cfg = GatewayConfig(httpPort = port, socksPort = 1080, dnsPort = 5353)
        val doh = DohResolver()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = HttpHttpsProxyServer(
            dohResolver = doh,
            configProvider = { cfg },
            preferredLanIpProvider = { "192.168.49.1" },
            isVpnAllowed = { true },
            isVpnActiveProvider = { true }
        )
        try {
            server.start(scope, "127.0.0.1", port)
            val verified = RelayHostDiscovery.verifyHostStatus(
                hostIp = "127.0.0.1",
                httpPort = port,
                allowLoopback = true
            )
            assertNotNull(verified)
            assertEquals("127.0.0.1", verified!!.hostIp)
            assertEquals(port, verified.httpPort)
            assertEquals(1080, verified.socksPort)
            assertEquals(5353, verified.dnsPort)
            assertTrue(verified.vpnActive)
        } finally {
            server.stop()
            doh.close()
            scope.cancel()
        }
    }

    @Test
    fun tunPacketRelayBuildsValidIcmpPortUnreachableForQuicUdp443() {
        val clientIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val quicServerIp = byteArrayOf(142.toByte(), 250.toByte(), 190.toByte(), 46)
        val udpPayload = ByteArray(32) { 0x42 }
        val totalLen = 20 + 8 + udpPayload.size
        val rawQuic = ByteArray(totalLen)
        rawQuic[0] = 0x45
        rawQuic[2] = ((totalLen ushr 8) and 0xFF).toByte()
        rawQuic[3] = (totalLen and 0xFF).toByte()
        rawQuic[8] = 64
        rawQuic[9] = TunPacketRelay.PROTOCOL_UDP.toByte()
        System.arraycopy(clientIp, 0, rawQuic, 12, 4)
        System.arraycopy(quicServerIp, 0, rawQuic, 16, 4)
        // srcPort = 54321, dstPort = 443 (QUIC)
        rawQuic[20] = ((54321 ushr 8) and 0xFF).toByte()
        rawQuic[21] = (54321 and 0xFF).toByte()
        rawQuic[22] = ((443 ushr 8) and 0xFF).toByte()
        rawQuic[23] = (443 and 0xFF).toByte()

        // Must NOT be parsed as DNS
        assertNull(TunPacketRelay.parseIpv4UdpDnsQuery(rawQuic, rawQuic.size))

        // Must produce valid RFC 792 ICMP Type 3 Code 3 reply
        val icmp = TunPacketRelay.buildIpv4IcmpPortUnreachable(rawQuic, rawQuic.size)
        assertNotNull(icmp)
        val pkt = icmp!!
        assertEquals(20 + 8 + 28, pkt.size)
        assertEquals(TunPacketRelay.PROTOCOL_ICMP, pkt[9].toInt() and 0xFF)
        // Swapped src/dst IP
        assertEquals(142, pkt[12].toInt() and 0xFF)
        assertEquals(10, pkt[16].toInt() and 0xFF)
        // ICMP Type 3 (Dest Unreachable), Code 3 (Port Unreachable)
        assertEquals(3, pkt[20].toInt() and 0xFF)
        assertEquals(3, pkt[21].toInt() and 0xFF)
        // Verify IPv4 & ICMP checksums validate to 0 when summed over header+payload
        val ipChecksum = ((pkt[10].toInt() and 0xFF) shl 8) or (pkt[11].toInt() and 0xFF)
        assertEquals(TunPacketRelay.computeIpHeaderChecksum(pkt, 0, 20), ipChecksum)
        assertEquals(0, TunPacketRelay.computeOnesComplementChecksum(pkt, 20, pkt.size - 20))
    }

    @Test
    fun tunPacketRelayParsesTcpOptionsSlicesZeroCopyAndHandlesSeqWrapAround() {
        val clientIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val serverIp = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
        val synOpts = TunPacketRelay.buildSynAckOptions(mss = 1400, includeWindowScale = true)
        val synPkt = TunPacketRelay.buildIpv4TcpPacket(
            srcIp = clientIp,
            dstIp = serverIp,
            srcPort = 45000,
            dstPort = 443,
            seqNum = 0xFFFFFFF0L,
            ackNum = 0L,
            flags = TunPacketRelay.TCP_SYN,
            windowSize = 65535,
            tcpOptions = synOpts
        )
        val parsedSyn = TunPacketRelay.parseIpv4TcpPacket(synPkt, synPkt.size)
        assertNotNull(parsedSyn)
        assertEquals(1400, parsedSyn!!.mssOption)
        assertEquals(7, parsedSyn.windowScaleOption)
        assertEquals(65535, parsedSyn.windowSize)
        assertEquals(0xFFFFFFF0L, parsedSyn.seqNum)

        // Zero-copy slice from larger shared buffer
        val sharedSlab = "HEADER_PREFIX_HELLO_RELAYGATE_TRAILING".toByteArray(Charsets.US_ASCII)
        val slicePkt = TunPacketRelay.buildIpv4TcpPacket(
            srcIp = serverIp,
            dstIp = clientIp,
            srcPort = 443,
            dstPort = 45000,
            seqNum = 1000L,
            ackNum = 2000L,
            flags = TunPacketRelay.TCP_ACK or TunPacketRelay.TCP_PSH,
            payload = sharedSlab,
            payloadOffset = 14,
            payloadLength = 15
        )
        val parsedSlice = TunPacketRelay.parseIpv4TcpPacket(slicePkt, slicePkt.size)
        assertNotNull(parsedSlice)
        assertEquals("HELLO_RELAYGATE", String(parsedSlice!!.payload, Charsets.US_ASCII))

        // 32-bit TCP sequence wrap-around arithmetic & packed Long key stability
        assertEquals(32, TunPacketRelay.seqDiff(0x00000010L, 0xFFFFFFF0L))
        assertEquals(-32, TunPacketRelay.seqDiff(0xFFFFFFF0L, 0x00000010L))
        val key1 = TunPacketRelay.buildSessionKey(45000, serverIp, 443)
        val key2 = TunPacketRelay.buildSessionKey(45001, serverIp, 443)
        assertTrue(key1 != key2)
    }

    private fun ipv4ToInt(ip: String): Int {
        val bytes = InetAddress.getByName(ip).address
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }
}
