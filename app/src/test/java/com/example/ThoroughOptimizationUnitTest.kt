package com.example

import com.example.model.AccessAddressType
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.network.AccessControlEngine
import com.example.network.DohResolver
import com.example.network.DomainRoutingEngine
import com.example.network.TunPacketRelay
import com.example.network.TunUdpDnsPacket
import com.example.service.ClientProxyVpnService
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests verifying the thorough optimization pass across:
 * 1. Compiled O(1)/O(labels) access control and domain routing indexes + PAC byte caching.
 * 2. Lazy OkHttpClient & bootstrap map initialization and deterministic clock handling in DohResolver.
 * 3. Zero-allocation IPv4/UDP DNS reply encoding with in-place transaction ID stamping and adaptive
 *    idle sweeper backoff in TunPacketRelay.
 * 4. Adaptive Client VPN heartbeat probing cadence in ClientProxyVpnService.
 */
class ThoroughOptimizationUnitTest {

    @Test
    fun accessControlEngine_compiledCacheHandlesExactCidrMacAndRuleInvalidation() {
        val rulesV1 = listOf(
            AccessControlRule(
                address = "192.168.43.10",
                addressType = AccessAddressType.IP,
                listType = AccessListType.BLACKLIST
            ),
            AccessControlRule(
                address = "10.20.30.0/24",
                addressType = AccessAddressType.IP,
                listType = AccessListType.BLACKLIST
            ),
            AccessControlRule(
                address = "AA-BB-CC-DD-EE-FF",
                addressType = AccessAddressType.MAC,
                listType = AccessListType.BLACKLIST
            ),
            AccessControlRule(
                address = "192.168.43.55",
                addressType = AccessAddressType.IP,
                listType = AccessListType.WHITELIST
            )
        )
        val blacklistConfig = GatewayConfig(
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = rulesV1
        )

        // Exact IP match
        assertFalse(AccessControlEngine.evaluate("192.168.43.10", null, blacklistConfig).allowed)
        // CIDR /24 match and non-match
        assertFalse(AccessControlEngine.evaluate("10.20.30.254", null, blacklistConfig).allowed)
        assertTrue(AccessControlEngine.evaluate("10.20.31.1", null, blacklistConfig).allowed)
        // MAC match with colon/lowercase normalization
        assertFalse(AccessControlEngine.evaluate("192.168.43.99", "aa:bb:cc:dd:ee:ff", blacklistConfig).allowed)
        // Disabled mode returns singleton fast-path decision
        val disabledCfg = blacklistConfig.copy(accessControlMode = AccessControlMode.DISABLED)
        val d1 = AccessControlEngine.evaluate("192.168.43.10", null, disabledCfg)
        val d2 = AccessControlEngine.evaluate("10.20.30.5", null, disabledCfg)
        assertTrue(d1.allowed)
        assertSame(d1, d2)

        // Whitelist mode allows host-local probes and explicitly whitelisted IP, blocks others
        val whitelistCfg = blacklistConfig.copy(accessControlMode = AccessControlMode.WHITELIST)
        assertTrue(AccessControlEngine.evaluate("127.0.0.1", null, whitelistCfg).allowed)
        assertTrue(AccessControlEngine.evaluate("192.168.43.55", null, whitelistCfg).allowed)
        assertFalse(AccessControlEngine.evaluate("192.168.43.56", null, whitelistCfg).allowed)

        // Updating rule list invalidates reference-keyed compiled index
        val rulesV2 = listOf(
            AccessControlRule(
                address = "192.168.43.56",
                addressType = AccessAddressType.IP,
                listType = AccessListType.WHITELIST
            )
        )
        val whitelistV2 = whitelistCfg.copy(accessRules = rulesV2)
        assertFalse(AccessControlEngine.evaluate("192.168.43.55", null, whitelistV2).allowed)
        assertTrue(AccessControlEngine.evaluate("192.168.43.56", null, whitelistV2).allowed)
    }

    @Test
    fun accessControlEngine_ipv4CidrEdgeCases_slash0AndSlash32() {
        val slash32 = GatewayConfig(
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = listOf(
                AccessControlRule("172.16.0.4/32", AccessAddressType.IP, AccessListType.BLACKLIST)
            )
        )
        assertFalse(AccessControlEngine.evaluate("172.16.0.4", null, slash32).allowed)
        assertTrue(AccessControlEngine.evaluate("172.16.0.5", null, slash32).allowed)

        val slash0 = GatewayConfig(
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = listOf(
                AccessControlRule("0.0.0.0/0", AccessAddressType.IP, AccessListType.BLACKLIST)
            )
        )
        assertFalse(AccessControlEngine.evaluate("192.168.1.1", null, slash0).allowed)
    }

    @Test
    fun domainRoutingEngine_compiledIndexPrecedenceAndPacByteCache() {
        val rules = listOf(
            DomainRoutingRule(pattern = "*.example.com", action = DomainRouteAction.BYPASS),
            DomainRoutingRule(pattern = "*.api.example.com", action = DomainRouteAction.SOCKS5),
            DomainRoutingRule(pattern = "exact.api.example.com", action = DomainRouteAction.BYPASS)
        )

        // Exact rule wins over deeper wildcard
        assertEquals(
            DomainRouteAction.BYPASS,
            DomainRoutingEngine.matchRule("exact.api.example.com", rules)?.action
        )
        // Deeper wildcard wins over parent wildcard
        assertEquals(
            DomainRouteAction.SOCKS5,
            DomainRoutingEngine.matchRule("v2.api.example.com", rules)?.action
        )
        // Parent wildcard matches sibling subdomain
        assertEquals(
            DomainRouteAction.BYPASS,
            DomainRoutingEngine.matchRule("www.example.com", rules)?.action
        )
        // Non-matching domain returns null
        assertNull(DomainRoutingEngine.matchRule("other-domain.org", rules))

        // Rule list update invalidates compiled reference cache
        val rulesV2 = listOf(
            DomainRoutingRule(pattern = "*.example.com", action = DomainRouteAction.SOCKS5)
        )
        assertEquals(
            DomainRouteAction.SOCKS5,
            DomainRoutingEngine.matchRule("www.example.com", rulesV2)?.action
        )

        // PAC UTF-8 byte caching returns identical array reference for unchanged inputs
        val cfg = GatewayConfig(httpPort = 8080, socksPort = 1080, domainRoutingRules = rules)
        val pac1 = DomainRoutingEngine.getCachedPacScriptBytes("192.168.43.1", cfg)
        val pac2 = DomainRoutingEngine.getCachedPacScriptBytes("192.168.43.1", cfg)
        assertSame(pac1, pac2)

        // Changing LAN IP or port invalidates PAC cache
        val pacDifferentIp = DomainRoutingEngine.getCachedPacScriptBytes("192.168.49.1", cfg)
        assertNotEquals(String(pac1), String(pacDifferentIp))
        assertTrue(String(pacDifferentIp).contains("192.168.49.1:8080"))

        val pacDifferentPort = DomainRoutingEngine.getCachedPacScriptBytes(
            "192.168.43.1",
            cfg.copy(httpPort = 8888)
        )
        assertTrue(String(pacDifferentPort).contains("192.168.43.1:8888"))
    }

    @Test
    fun dohResolver_lazyInitializationDoesNotConstructOkHttpClientUntilUsed() {
        val resolver = DohResolver()
        assertFalse(
            "OkHttpClient should stay uninitialized on fresh DohResolver construction",
            resolver.isHttpClientInitializedForTest()
        )
        // Closing an unused DohResolver must not eagerly construct OkHttpClient
        resolver.close()
        assertFalse(
            "Closing unused DohResolver must not initialize OkHttpClient",
            resolver.isHttpClientInitializedForTest()
        )
    }

    @Test
    fun tunPacketRelay_zeroAllocDnsReplyMatchesLegacyAndStampsTxIdWithoutMutatingCache() {
        val query = TunUdpDnsPacket(
            srcIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1),
            dstIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 2),
            srcPort = 54321,
            dstPort = 53,
            dnsPayload = byteArrayOf(0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00)
        )
        val cachedResponse = byteArrayOf(
            0xAA.toByte(), 0xBB.toByte(),
            0x81.toByte(), 0x80.toByte(),
            0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
            0x03, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(), 0x00
        )
        val originalCachedCopy = cachedResponse.copyOf()

        val scratch = ByteArray(1500)
        val writtenLen = TunPacketRelay.writeIpv4UdpReplyPacketInto(
            query = query,
            dnsResponsePayload = cachedResponse,
            dnsResponseLength = cachedResponse.size,
            overrideTxId0 = 0x12,
            overrideTxId1 = 0x34,
            out = scratch
        )

        assertEquals(28 + cachedResponse.size, writtenLen)
        // Cached array must NOT be mutated
        assertArrayEquals(originalCachedCopy, cachedResponse)

        // Stamped TX ID in encoded packet must match incoming query (0x12, 0x34)
        assertEquals(0x12.toByte(), scratch[28])
        assertEquals(0x34.toByte(), scratch[29])

        // Verify swapped IPv4 src/dst addresses and UDP src/dst ports
        assertArrayEquals(query.dstIp, scratch.copyOfRange(12, 16))
        assertArrayEquals(query.srcIp, scratch.copyOfRange(16, 20))
        val encodedSrcPort = ((scratch[20].toInt() and 0xFF) shl 8) or (scratch[21].toInt() and 0xFF)
        val encodedDstPort = ((scratch[22].toInt() and 0xFF) shl 8) or (scratch[23].toInt() and 0xFF)
        assertEquals(query.dstPort, encodedSrcPort)
        assertEquals(query.srcPort, encodedDstPort)

        // Verify IPv4 header checksum is valid (ones-complement over all 20 bytes including checksum == 0)
        assertEquals(0, TunPacketRelay.computeOnesComplementChecksum(scratch, 0, 20))

        // Verify UDP checksum is valid (ones-complement sum including checksum == 0xFFFF -> 0)
        val verifyCheck = TunPacketRelay.computeTransportChecksum(
            srcIp = query.dstIp,
            dstIp = query.srcIp,
            protocol = TunPacketRelay.PROTOCOL_UDP,
            segment = scratch,
            segmentOffset = 20,
            segmentLen = 8 + cachedResponse.size
        )
        assertEquals(0, verifyCheck)

        // Buffer too small safely returns -1
        assertEquals(
            -1,
            TunPacketRelay.writeIpv4UdpReplyPacketInto(
                query = query,
                dnsResponsePayload = cachedResponse,
                out = ByteArray(10)
            )
        )
    }

    @Test
    fun tunPacketRelay_adaptiveSweeperBackoffCadence() {
        assertEquals(
            TunPacketRelay.SWEEPER_IDLE_INTERVAL_MS,
            TunPacketRelay.computeSweeperDelayMs(activeSessionCount = 0)
        )
        assertEquals(
            TunPacketRelay.SWEEPER_ACTIVE_INTERVAL_MS,
            TunPacketRelay.computeSweeperDelayMs(activeSessionCount = 1)
        )
        assertEquals(
            TunPacketRelay.SWEEPER_ACTIVE_INTERVAL_MS,
            TunPacketRelay.computeSweeperDelayMs(activeSessionCount = 42)
        )
    }

    @Test
    fun clientProxyVpnService_adaptiveHeartbeatProbeCadence() {
        // Tick 1 always probes to establish initial RTT
        assertTrue(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 1,
                secondsSinceLastTraffic = 0L,
                secondsSinceLastProbe = 0L,
                consecutiveHostFails = 0
            )
        )
        // Active traffic suppresses redundant probes at 6s, 12s, 18s and refreshes RTT at 24s
        assertFalse(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 7,
                secondsSinceLastTraffic = 1L,
                secondsSinceLastProbe = 6L,
                consecutiveHostFails = 0
            )
        )
        assertFalse(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 19,
                secondsSinceLastTraffic = 2L,
                secondsSinceLastProbe = 18L,
                consecutiveHostFails = 0
            )
        )
        assertTrue(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 25,
                secondsSinceLastTraffic = 0L,
                secondsSinceLastProbe = 24L,
                consecutiveHostFails = 0
            )
        )
        // Idle tunnel relaxes heartbeat probing from 6s to 15s
        assertFalse(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 10,
                secondsSinceLastTraffic = 10L,
                secondsSinceLastProbe = 10L,
                consecutiveHostFails = 0
            )
        )
        assertTrue(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 16,
                secondsSinceLastTraffic = 16L,
                secondsSinceLastProbe = 15L,
                consecutiveHostFails = 0
            )
        )
        // Any prior host failure drops immediately back to 6s aggressive probing
        assertTrue(
            ClientProxyVpnService.shouldProbeHostHeartbeat(
                tickCount = 10,
                secondsSinceLastTraffic = 0L,
                secondsSinceLastProbe = 6L,
                consecutiveHostFails = 1
            )
        )
    }
}
