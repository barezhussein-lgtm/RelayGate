package com.example

import com.example.data.audit.AuditCategory
import com.example.data.audit.AuditCryptoEngine
import com.example.data.audit.AuditEventEntity
import com.example.data.audit.AuditLogRepository
import com.example.data.audit.AuditSensitivePayload
import com.example.data.audit.AuditTrendRange
import com.example.data.audit.DataVolumeBucketEntity
import com.example.model.AccessAddressType
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.BackpressureLevel
import com.example.model.ClientConnectionStatus
import com.example.model.ClientPriority
import com.example.model.ClientQosLane
import com.example.model.ConnectedClient
import com.example.model.DiscoverySource
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.NetworkDeviceType
import com.example.model.ProtocolType
import com.example.model.SignalStrengthLevel
import com.example.model.ThroughputProfile
import com.example.model.TrafficStatus
import com.example.network.AccessControlEngine
import com.example.network.ClientConnectionQuotaManager
import com.example.network.DeviceMetadataClassifier
import com.example.network.DnsPacketParser
import com.example.network.DohResolver
import com.example.network.DomainRoutingEngine
import com.example.network.FairQosScheduler
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import com.example.network.ObjectPool
import com.example.network.ProxySecurityGuard
import com.example.network.RelayBackpressureController
import com.example.network.RelayBufferPool
import com.example.network.SocketRelayEngine
import com.example.network.Socks5ProxyServer
import com.example.network.SpeedTestEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.ServerSocket
import androidx.compose.material3.windowsizeclass.WindowHeightSizeClass
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.ui.unit.dp
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.AdaptiveNavigationType
import org.junit.Assert.assertFalse
import java.net.Socket

class ProxyProtocolUnitTest {

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun dnsPacketParser_buildsAndParsesQueryRoundTrip() {
        val packet = DnsPacketParser.buildQueryPacket("api.example.com", DnsPacketParser.TYPE_A)
        val parsed = DnsPacketParser.parseQuery(packet)
        assertNotNull(parsed)
        assertEquals("api.example.com", parsed!!.domain)
        assertEquals(DnsPacketParser.TYPE_A, parsed.qType)
        assertEquals("A", parsed.qTypeName)
    }

    @Test
    fun dnsPacketParser_patchesTransactionIdAndBuildsRefusedError() {
        val query = DnsPacketParser.buildQueryPacket("dns.google", DnsPacketParser.TYPE_AAAA)
        val refused = DnsPacketParser.buildErrorResponse(query, query.size, rcode = 5)
        val parsed = DnsPacketParser.parseResponse(refused)
        assertNotNull(parsed)
        assertEquals(5, parsed!!.rcode)
        assertEquals("REFUSED", parsed.rcodeName)

        val patched = DnsPacketParser.patchTransactionId(refused, 0x42AB)
        val parsedPatched = DnsPacketParser.parseResponse(patched)
        assertEquals(0x42AB, parsedPatched!!.transactionId)
    }

    @Test
    fun httpProxy_servesPacAndBlocksPlaintextDnsPort53WhenForceDohEnabled() = runBlocking {
        val port = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = GatewayConfig(
            httpPort = port,
            socksPort = 1080,
            proxyDnsViaDoh = true
        )
        val server = HttpHttpsProxyServer(
            dohResolver = DohResolver(),
            configProvider = { config },
            preferredLanIpProvider = { "192.168.43.1" },
            isVpnAllowed = { true }
        )
        server.start(scope, "127.0.0.1", port)
        try {
            // 1. Verify PAC Auto-Config script endpoint
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    "GET /proxy.pac HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                s.getOutputStream().flush()
                val text = s.getInputStream().bufferedReader().readText()
                assertTrue(text.contains("200 OK"))
                assertTrue(text.contains("FindProxyForURL"))
                assertTrue(text.contains("PROXY 192.168.43.1:$port"))
                assertTrue(text.contains("SOCKS5 192.168.43.1:1080"))
            }

            // 2. Verify Force DoH blocks raw CONNECT to plaintext port 53
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    "CONNECT 8.8.8.8:53 HTTP/1.1\r\nHost: 8.8.8.8:53\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                s.getOutputStream().flush()
                val statusLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 403 Forbidden for port 53 bypass, got: $statusLine", statusLine.contains("403"))
            }
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun socks5Proxy_completesHandshakeAndBlocksPlaintextPort53WhenForceDohEnabled() = runBlocking {
        val port = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = GatewayConfig(
            socksPort = port,
            proxyDnsViaDoh = true
        )
        val server = Socks5ProxyServer(
            dohResolver = DohResolver(),
            configProvider = { config },
            isVpnAllowed = { true }
        )
        server.start(scope, "127.0.0.1", port)
        try {
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                val out = s.getOutputStream()
                val input = DataInputStream(s.getInputStream())

                // Greeting: VER=5, NMETHODS=1, NO AUTH(0)
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                assertEquals(0x05, input.readUnsignedByte())
                assertEquals(0x00, input.readUnsignedByte())

                // CONNECT 8.8.8.8:53 (IPv4) -> must be blocked by Force DoH (REP=0x02)
                out.write(byteArrayOf(0x05, 0x01, 0x00, 0x01, 8, 8, 8, 8, 0x00, 53))
                out.flush()
                val reply = ByteArray(10)
                input.readFully(reply)
                assertEquals(0x05.toByte(), reply[0])
                assertEquals(0x02.toByte(), reply[1])
            }
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun socketRelayEngine_blocksAdTrackersAndCustomDomains() {
        val shieldOff = GatewayConfig(
            adTrackerShieldEnabled = false,
            customBlockedDomains = setOf("telemetry.custom.io")
        )
        assertTrue(com.example.network.SocketRelayEngine.isDomainBlocked("sub.telemetry.custom.io", shieldOff))
        assertTrue(!com.example.network.SocketRelayEngine.isDomainBlocked("ads.doubleclick.net", shieldOff))

        val shieldOn = shieldOff.copy(adTrackerShieldEnabled = true)
        assertTrue(com.example.network.SocketRelayEngine.isDomainBlocked("ads.doubleclick.net", shieldOn))
        assertTrue(!com.example.network.SocketRelayEngine.isDomainBlocked("cloudflare.com", shieldOn))
    }

    @Test
    fun httpProxy_blocksDeniedClientIpAcrossBridge() = runBlocking {
        val port = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = GatewayConfig(
            httpPort = port,
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = listOf(
                AccessControlRule(
                    address = "127.0.0.1",
                    addressType = AccessAddressType.IP,
                    listType = AccessListType.BLACKLIST,
                    label = "Blocked loopback test"
                )
            )
        )
        val server = HttpHttpsProxyServer(
            dohResolver = DohResolver(),
            configProvider = { config },
            preferredLanIpProvider = { "192.168.43.1" },
            isVpnAllowed = { true }
        )
        server.start(scope, "127.0.0.1", port)
        try {
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                s.getOutputStream().flush()
                val statusLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 403 for blocked client IP, got: $statusLine", statusLine.contains("403"))
            }
        } finally {
            server.stop()
            scope.cancel()
        }
    }

    @Test
    fun accessControlEngine_enforcesIpCidrMacBlacklistAndWhitelistModes() {
        // 1. Address parsing & normalization (IPv4, CIDR, MAC with hyphens)
        val parsedMac = AccessControlEngine.parseAndValidateAddress("aa-bb-cc-dd-ee-ff")
        assertNotNull(parsedMac)
        assertEquals("AA:BB:CC:DD:EE:FF", parsedMac!!.normalized)
        assertEquals(AccessAddressType.MAC, parsedMac.type)

        val parsedCidr = AccessControlEngine.parseAndValidateAddress("192.168.43.0/24")
        assertNotNull(parsedCidr)
        assertEquals("192.168.43.0/24", parsedCidr!!.normalized)
        assertEquals(AccessAddressType.IP, parsedCidr.type)

        // 2. Blacklist mode blocks matching CIDR subnet or MAC address
        val blacklistConfig = GatewayConfig(
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = listOf(
                AccessControlRule("192.168.50.0/24", AccessAddressType.IP, AccessListType.BLACKLIST),
                AccessControlRule("AA:BB:CC:DD:EE:FF", AccessAddressType.MAC, AccessListType.BLACKLIST)
            )
        )
        assertTrue(!AccessControlEngine.evaluate("192.168.50.42", null, blacklistConfig).allowed)
        assertTrue(!AccessControlEngine.evaluate("192.168.43.10", "aa:bb:cc:dd:ee:ff", blacklistConfig).allowed)
        assertTrue(AccessControlEngine.evaluate("192.168.43.10", "11:22:33:44:55:66", blacklistConfig).allowed)

        // 3. Whitelist mode blocks unknown LAN devices and permits only whitelisted IP or MAC
        val whitelistConfig = GatewayConfig(
            accessControlMode = AccessControlMode.WHITELIST,
            accessRules = listOf(
                AccessControlRule("192.168.43.88", AccessAddressType.IP, AccessListType.WHITELIST),
                AccessControlRule("DE:AD:BE:EF:00:01", AccessAddressType.MAC, AccessListType.WHITELIST)
            )
        )
        assertTrue(AccessControlEngine.evaluate("192.168.43.88", null, whitelistConfig).allowed)
        assertTrue(AccessControlEngine.evaluate("192.168.43.99", "de-ad-be-ef-00-01", whitelistConfig).allowed)
        assertTrue(!AccessControlEngine.evaluate("192.168.43.99", "11:22:33:44:55:66", whitelistConfig).allowed)

        // 4. Disabled mode pauses filtering
        val openConfig = whitelistConfig.copy(accessControlMode = AccessControlMode.DISABLED)
        assertTrue(AccessControlEngine.evaluate("192.168.43.99", "11:22:33:44:55:66", openConfig).allowed)
    }

    @Test
    fun telemetryStore_tracksPerDeviceBandwidthHistoryAndStatus() {
        val testIp = "192.168.43.77"
        com.example.network.GatewayTelemetryStore.onConnectionOpened(
            clientIp = testIp,
            protocol = com.example.model.ProtocolType.HTTPS,
            target = "cloudflare.com:443",
            connectLatencyMs = 18L
        )
        com.example.network.GatewayTelemetryStore.recordBytes(
            clientIp = testIp,
            upBytes = 2048L,
            downBytes = 8192L
        )
        com.example.network.GatewayTelemetryStore.publishSecondTick()

        val client = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == testIp }
        assertNotNull(client)
        assertEquals(2048L, client!!.currentUpBps)
        assertEquals(8192L, client.currentDownBps)
        assertEquals(com.example.model.ClientConnectionStatus.ACTIVE, client.connectionStatus)
        assertTrue(client.bandwidthHistory.isNotEmpty())

        com.example.network.GatewayTelemetryStore.onConnectionClosed(testIp)
    }

    @Test
    fun auditCryptoEngine_encryptsDecryptsAndDetectsTampering() {
        val original = AuditSensitivePayload(
            clientIp = "192.168.43.25",
            clientMac = "AA:BB:CC:DD:EE:FF",
            target = "api.github.com:443",
            detail = "Blocked by Whitelist mode | extra:colons#123"
        )
        val enc1 = AuditCryptoEngine.encryptPayload(original)
        val enc2 = AuditCryptoEngine.encryptPayload(original)

        // Random IV guarantees distinct ciphertexts for identical payloads
        assertTrue(enc1 != enc2)
        assertTrue(enc1.startsWith("v1:"))

        val decrypted = AuditCryptoEngine.decryptPayload(enc1)
        assertEquals(original, decrypted)

        // Tampering with ciphertext must fail GCM authentication tag verification
        val tampered = enc1.dropLast(2) + if (enc1.endsWith("ff")) "00" else "ff"
        assertEquals(null, AuditCryptoEngine.decryptPayload(tampered))
    }

    @Test
    fun auditHashChain_verifiesValidChainAndDetectsAlteration() {
        val t1 = 1_700_000_000_000L
        val t2 = 1_700_000_005_000L
        val p1 = AuditCryptoEngine.encryptPayload(
            AuditSensitivePayload("192.168.43.10", null, "cloudflare.com:443", "Tunneled via HTTPS")
        )
        val h1 = AuditCryptoEngine.computeEntryHash(
            previousHash = AuditCryptoEngine.GENESIS_HASH,
            timestampMillis = t1,
            category = AuditCategory.CONNECTION.id,
            protocol = "HTTPS",
            status = "TUNNELED",
            encryptedPayload = p1,
            bytesTransferred = 4096L,
            latencyMs = 22L
        )
        val e1 = AuditEventEntity(
            id = 1L,
            timestampMillis = t1,
            category = AuditCategory.CONNECTION.id,
            protocol = "HTTPS",
            status = "TUNNELED",
            encryptedPayload = p1,
            latencyMs = 22L,
            bytesTransferred = 4096L,
            previousHash = AuditCryptoEngine.GENESIS_HASH,
            entryHash = h1
        )

        val p2 = AuditCryptoEngine.encryptPayload(
            AuditSensitivePayload("192.168.43.99", "DE:AD:BE:EF:00:01", "8.8.8.8:53", "Blocked by Force DoH")
        )
        val h2 = AuditCryptoEngine.computeEntryHash(
            previousHash = h1,
            timestampMillis = t2,
            category = AuditCategory.BLOCKED.id,
            protocol = "HTTPS",
            status = "BLOCKED",
            encryptedPayload = p2,
            bytesTransferred = 0L,
            latencyMs = null
        )
        val e2 = AuditEventEntity(
            id = 2L,
            timestampMillis = t2,
            category = AuditCategory.BLOCKED.id,
            protocol = "HTTPS",
            status = "BLOCKED",
            encryptedPayload = p2,
            latencyMs = null,
            bytesTransferred = 0L,
            previousHash = h1,
            entryHash = h2
        )

        val validResult = AuditLogRepository.verifyEventChain(listOf(e1, e2))
        assertTrue(validResult.first)
        assertEquals(null, validResult.second)

        // Mutating event #1 status without recomputing chain must fail verification
        val tamperedE1 = e1.copy(status = "BLOCKED")
        val invalidResult = AuditLogRepository.verifyEventChain(listOf(tamperedE1, e2))
        assertTrue(!invalidResult.first)
        assertEquals(1L, invalidResult.second)
    }

    @Test
    fun auditVolumeTrends_aggregatesMinuteBucketsIntoRangeWindows() {
        val baseHour = 1_700_000_000_000L - (1_700_000_000_000L % 3_600_000L)
        val raw = listOf(
            DataVolumeBucketEntity(
                bucketStartMillis = baseHour,
                bytesUp = 1000L,
                bytesDown = 5000L,
                connectionAttempts = 4,
                blockedAttempts = 1,
                dnsQueries = 6,
                peakActiveClients = 2
            ),
            DataVolumeBucketEntity(
                bucketStartMillis = baseHour + 60_000L,
                bytesUp = 2500L,
                bytesDown = 7500L,
                connectionAttempts = 3,
                blockedAttempts = 2,
                dnsQueries = 5,
                peakActiveClients = 3
            )
        )

        val aggregated = AuditLogRepository.aggregateBuckets(raw, AuditTrendRange.ONE_HOUR)
        assertEquals(1, aggregated.size)
        val pt = aggregated.first()
        assertEquals(3500L, pt.bytesUp)
        assertEquals(12500L, pt.bytesDown)
        assertEquals(7, pt.connectionAttempts)
        assertEquals(3, pt.blockedAttempts)
        assertEquals(11, pt.dnsQueries)
        assertEquals(3, pt.peakActiveClients)
    }

    @Test
    fun domainRoutingEngine_validatesPatternsRejectsInjectionAndMatchesSpecificity() {
        // Normalization strips scheme, port, path, and lowercases
        assertEquals("netflix.com", DomainRoutingEngine.normalizeAndValidatePattern("https://NETFLIX.com:443/browse"))
        assertEquals("*.internal.corp", DomainRoutingEngine.normalizeAndValidatePattern("  *.INTERNAL.CORP. "))
        assertEquals("*.local", DomainRoutingEngine.normalizeAndValidatePattern("*.local"))

        // Rejects PAC JS injection attempts, spaces, quotes, and malformed domains
        assertNull(DomainRoutingEngine.normalizeAndValidatePattern("evil.com\"); alert(1);//"))
        assertNull(DomainRoutingEngine.normalizeAndValidatePattern("bad domain.com"))
        assertNull(DomainRoutingEngine.normalizeAndValidatePattern("not_a_host"))
        assertNull(DomainRoutingEngine.normalizeAndValidatePattern("http://"))

        // Specificity matching: narrower subdomain rule beats broader parent wildcard
        val rules = listOf(
            DomainRoutingRule("*.example.com", DomainRouteAction.BYPASS, "Broad bypass"),
            DomainRoutingRule("secure.example.com", DomainRouteAction.SOCKS5, "Force SOCKS5"),
            DomainRoutingRule("bank.local", DomainRouteAction.BYPASS, "Local bank")
        )

        val broadMatch = DomainRoutingEngine.matchRule("cdn.example.com", rules)
        assertNotNull(broadMatch)
        assertEquals(DomainRouteAction.BYPASS, broadMatch!!.action)

        val specificMatch = DomainRoutingEngine.matchRule("api.secure.example.com", rules)
        assertNotNull(specificMatch)
        assertEquals(DomainRouteAction.SOCKS5, specificMatch!!.action)
        assertEquals("secure.example.com", specificMatch.pattern)

        assertNull(DomainRoutingEngine.matchRule("unmatched.org", rules))
    }

    @Test
    fun domainRoutingEngine_generatesPacWithBypassAndSocks5Rules() {
        val config = GatewayConfig(
            httpEnabled = true,
            httpPort = 8080,
            socksEnabled = true,
            socksPort = 1080,
            domainRoutingRules = listOf(
                DomainRoutingRule("netflix.com", DomainRouteAction.BYPASS, "Streaming direct"),
                DomainRoutingRule("*.onion.proxy", DomainRouteAction.SOCKS5, "SOCKS5 tunnel"),
                // Even if corrupted input ever reached config, buildPacScript filters it out
                DomainRoutingRule("bad\");return \"DIRECT\";//", DomainRouteAction.BYPASS)
            )
        )

        val pac = DomainRoutingEngine.buildPacScript("192.168.43.1", config)
        assertTrue(pac.contains("function FindProxyForURL(url, host)"))
        assertTrue(pac.contains("if (h === \"netflix.com\" || dnsDomainIs(h, \".netflix.com\"))"))
        assertTrue(pac.contains("return \"PROXY 192.168.43.1:8080; SOCKS5 192.168.43.1:1080; DIRECT\"; // Host VPN Bypass"))
        assertTrue(pac.contains("if (h === \"onion.proxy\" || dnsDomainIs(h, \".onion.proxy\"))"))
        assertTrue(pac.contains("return \"SOCKS5 192.168.43.1:1080; PROXY 192.168.43.1:8080; DIRECT\";"))
        assertTrue(!pac.contains("bad\");"))
    }

    @Test
    fun speedTestEngine_computesMbpsAndJitterAccurately() {
        // 1,250,000 bytes in 1 second = 10,000,000 bits/sec = 10.0 Mbps
        assertEquals(10.0, SpeedTestEngine.bytesAndNanosToMbps(1_250_000L, 1_000_000_000L), 0.001)
        assertEquals(0.0, SpeedTestEngine.bytesAndNanosToMbps(0L, 1_000_000_000L), 0.001)
        assertEquals(0.0, SpeedTestEngine.bytesAndNanosToMbps(1000L, 0L), 0.001)

        // Jitter of [20, 26, 22, 30] -> diffs [6, 4, 8] -> mean = 6.0 ms
        assertEquals(6.0, SpeedTestEngine.computeJitterMs(listOf(20.0, 26.0, 22.0, 30.0)), 0.001)
        assertEquals(0.0, SpeedTestEngine.computeJitterMs(listOf(15.0)), 0.001)
    }

    @Test
    fun relayBufferPool_reusesBoundedSlabsAndTrimsCleanly() {
        RelayBufferPool.trimTo(0)
        val first = RelayBufferPool.rent()
        assertEquals(RelayBufferPool.BUFFER_SIZE_BYTES, first.size)
        RelayBufferPool.release(first)
        assertEquals(1, RelayBufferPool.stats().available)

        val second = RelayBufferPool.rent()
        assertTrue("Expected pooled buffer reuse", second === first)
        RelayBufferPool.release(second)

        // Verify trim releases idle pooled buffers
        val evicted = RelayBufferPool.trimTo(0)
        assertEquals(1, evicted)
        assertEquals(0, RelayBufferPool.stats().available)
    }

    @Test
    fun sharedObjectPool_reusesTieredBuffersAndPreventsDoubleRelease() {
        val customPool = ObjectPool(maxPoolSize = 2, factory = { StringBuilder() }, reset = { it.setLength(0) })
        val firstSb = customPool.borrow { sb ->
            sb.append("payload")
            sb
        }
        assertEquals(0, firstSb.length) // reset invoked on release
        assertEquals(1, customPool.metrics().available)
        customPool.borrow { sb ->
            assertTrue("Expected ObjectPool reuse", sb === firstSb)
        }

        // Verify tiered PooledByteBuffer handles reuse and guard against double-close
        RelayBufferPool.trimTo(0)
        val headerHandle = RelayBufferPool.borrowHeaderBuffer()
        val headerArr = headerHandle.array
        assertEquals(RelayBufferPool.HEADER_BUFFER_BYTES, headerArr.size)
        headerHandle.close()
        headerHandle.close() // Double close must be a safe no-op
        assertEquals(1, RelayBufferPool.stats().headerAvailable)

        RelayBufferPool.borrowHeaderBuffer().use { reused ->
            assertTrue("Expected 8 KB header buffer reuse", reused.array === headerArr)
        }

        val packetHandle = RelayBufferPool.borrowPacketBuffer()
        val packetArr = packetHandle.array
        assertEquals(RelayBufferPool.PACKET_BUFFER_BYTES, packetArr.size)
        packetHandle.close()
        assertEquals(1, RelayBufferPool.stats().packetAvailable)
        RelayBufferPool.borrowPacketBuffer().use { reused ->
            assertTrue("Expected 4 KB packet buffer reuse", reused.array === packetArr)
        }
        RelayBufferPool.trimTo(0)
    }

    @Test
    fun relayBackpressureController_throttlesAndBoundsInFlightBufferMemory() = runBlocking {
        RelayBackpressureController.resetForTest()
        try {
            // Pin heap percent low so tests deterministically exercise buffer thresholds
            RelayBackpressureController.heapPercentProvider = { 20 }
            RelayBackpressureController.configureBudgetBytes(128 * 1024L) // 128 KB budget: soft ~83KB, hard ~115KB

            // 1. Normal fast path (<65%) grants full 16 KB chunk with zero delay
            val p1 = RelayBackpressureController.acquireReadBudget(16 * 1024)
            assertEquals(BackpressureLevel.NORMAL, p1.level)
            assertEquals(16 * 1024, p1.allowedChunkBytes)

            // Reserve up to 80 KB (5 * 16 KB = 80 KB), next 16 KB crosses 83.2 KB soft threshold
            val heldPermits = mutableListOf(p1)
            repeat(4) { heldPermits.add(RelayBackpressureController.acquireReadBudget(16 * 1024)) }

            val softPermit = RelayBackpressureController.acquireReadBudget(16 * 1024)
            assertEquals(BackpressureLevel.SOFT_THROTTLE, softPermit.level)
            assertEquals(RelayBackpressureController.THROTTLED_CHUNK_BYTES, softPermit.allowedChunkBytes)
            assertTrue(softPermit.waitedMs > 0L)
            heldPermits.add(softPermit)

            // Push in-flight above hard ceiling (115 KB) and verify next acquire pauses until release
            while (RelayBackpressureController.stats().inFlightBytes < 112 * 1024L) {
                heldPermits.add(RelayBackpressureController.acquireReadBudget(16 * 1024))
            }

            val waitingAcquire = async(Dispatchers.Default) {
                RelayBackpressureController.acquireReadBudget(16 * 1024)
            }
            // Release all held permits after a brief delay so the suspended reader resumes cleanly
            launch(Dispatchers.Default) {
                delay(25L)
                heldPermits.forEach { RelayBackpressureController.releaseWriteBudget(it.reservedBytes) }
            }
            val resumedPermit = waitingAcquire.await()
            assertTrue("Expected backpressure pause before resuming", resumedPermit.waitedMs >= 12L)
            RelayBackpressureController.releaseWriteBudget(resumedPermit.reservedBytes)
            assertEquals(0L, RelayBackpressureController.stats().inFlightBytes)
            assertTrue(RelayBackpressureController.stats().throttleEvents >= 2L)

            // 2. Verify SocketRelayEngine.pumpStream transfers data cleanly under active backpressure
            val payload = ByteArray(96 * 1024) { idx -> (idx % 251).toByte() }
            val out = ByteArrayOutputStream()
            var countedBytes = 0L
            SocketRelayEngine.pumpStream(ByteArrayInputStream(payload), out) { n ->
                countedBytes += n
            }
            assertEquals(payload.size.toLong(), countedBytes)
            assertArrayEquals(payload, out.toByteArray())
            assertEquals(0L, RelayBackpressureController.stats().inFlightBytes)
        } finally {
            RelayBackpressureController.resetForTest()
        }
    }

    @Test
    fun proxySecurityGuard_enforcesConstantTimeAuthAndRejectsBlankPasswords() {
        assertTrue(
            ProxySecurityGuard.verifyCredentialsConstantTime("relay", "S3cur3!Pass", "relay", "S3cur3!Pass")
        )
        assertTrue(
            !ProxySecurityGuard.verifyCredentialsConstantTime("relay", "S3cur3!Pass", "relay", "wrong")
        )
        assertTrue(
            !ProxySecurityGuard.verifyCredentialsConstantTime("relay", "", "relay", "")
        )

        val validBasic = "Basic " + java.util.Base64.getEncoder()
            .encodeToString("relay:S3cur3!Pass".toByteArray(Charsets.UTF_8))
        val wrongBasic = "Basic " + java.util.Base64.getEncoder()
            .encodeToString("relay:wrong".toByteArray(Charsets.UTF_8))
        assertTrue(ProxySecurityGuard.verifyBasicAuthHeader(validBasic, "relay", "S3cur3!Pass"))
        assertTrue(!ProxySecurityGuard.verifyBasicAuthHeader(wrongBasic, "relay", "S3cur3!Pass"))
        assertTrue(!ProxySecurityGuard.verifyBasicAuthHeader(validBasic, "relay", ""))
        assertTrue(!ProxySecurityGuard.verifyBasicAuthHeader("Bearer token", "relay", "S3cur3!Pass"))
    }

    @Test
    fun proxySecurityGuard_validatesDohEndpointsAndBlocksSelfProxyLoops() {
        // Valid public HTTPS DoH endpoints
        assertNull(ProxySecurityGuard.validateDohEndpointUrl("https://cloudflare-dns.com/dns-query"))
        assertNull(ProxySecurityGuard.validateDohEndpointUrl("https://dns.google/dns-query"))

        // Reject plaintext HTTP, localhost, loopback, metadata link-local, and embedded userinfo
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("http://cloudflare-dns.com/dns-query"))
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("https://127.0.0.1/dns-query"))
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("https://localhost/dns-query"))
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("https://169.254.169.254/latest/meta-data/"))
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("https://[::1]/dns-query"))
        assertNotNull(ProxySecurityGuard.validateDohEndpointUrl("https://user:pass@dns.google/dns-query"))

        // Self-proxy recursion detection
        val cfg = GatewayConfig(httpPort = 8080, socksPort = 1080, dnsPort = 5353, dnsEnabled = true)
        assertTrue(ProxySecurityGuard.isSelfProxyTarget("127.0.0.1", 8080, cfg, "192.168.43.1"))
        assertTrue(ProxySecurityGuard.isSelfProxyTarget("192.168.43.1", 1080, cfg, "192.168.43.1"))
        assertTrue(ProxySecurityGuard.isSelfProxyTarget("localhost", 5353, cfg, "192.168.43.1"))
        assertTrue(!ProxySecurityGuard.isSelfProxyTarget("1.1.1.1", 443, cfg, "192.168.43.1"))
        assertTrue(!ProxySecurityGuard.isSelfProxyTarget("127.0.0.1", 9999, cfg, "192.168.43.1"))
    }

    @Test
    fun httpProxy_enforcesAccessControlOnStatusAndPacAndBlocksHeaderFloodAndSelfLoop() = runBlocking {
        val port = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        // 1. Blacklisted client must be blocked even on /status and /proxy.pac
        val blockedCfg = GatewayConfig(
            httpPort = port,
            accessControlMode = AccessControlMode.BLACKLIST,
            accessRules = listOf(
                AccessControlRule("127.0.0.1", AccessAddressType.IP, AccessListType.BLACKLIST)
            )
        )
        val blockedServer = HttpHttpsProxyServer(
            dohResolver = DohResolver(),
            configProvider = { blockedCfg },
            preferredLanIpProvider = { "192.168.43.1" },
            isVpnAllowed = { true }
        )
        blockedServer.start(scope, "127.0.0.1", port)
        try {
            for (endpoint in listOf("/status", "/proxy.pac")) {
                Socket("127.0.0.1", port).use { s ->
                    s.soTimeout = 3000
                    s.getOutputStream().write(
                        "GET $endpoint HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nConnection: close\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII)
                    )
                    s.getOutputStream().flush()
                    val statusLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                    assertTrue("Expected 403 for blacklisted IP on $endpoint, got: $statusLine", statusLine.contains("403"))
                }
            }
        } finally {
            blockedServer.stop()
        }

        // 2. Allowed client: excessive headers (>64) -> 431, self-proxy CONNECT -> 403
        val openPort = findFreePort()
        val openCfg = GatewayConfig(
            httpPort = openPort,
            socksPort = 1080,
            loopbackIsolationEnabled = true
        )
        val doh = DohResolver()
        val openServer = HttpHttpsProxyServer(
            dohResolver = doh,
            configProvider = { openCfg },
            preferredLanIpProvider = { "192.168.43.1" },
            isVpnAllowed = { true }
        )
        openServer.start(scope, "127.0.0.1", openPort)
        try {
            // Header flood > MAX_HTTP_HEADERS
            Socket("127.0.0.1", openPort).use { s ->
                s.soTimeout = 3000
                val req = buildString {
                    append("GET /status HTTP/1.1\r\n")
                    for (i in 1..70) {
                        append("X-Header-$i: value\r\n")
                    }
                    append("\r\n")
                }
                s.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                s.getOutputStream().flush()
                val statusLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 431 for header flood, got: $statusLine", statusLine.contains("431"))
            }

            // Self-proxy recursion attempt
            Socket("127.0.0.1", openPort).use { s ->
                s.soTimeout = 3000
                s.getOutputStream().write(
                    "CONNECT 127.0.0.1:$openPort HTTP/1.1\r\nHost: 127.0.0.1:$openPort\r\n\r\n"
                        .toByteArray(Charsets.US_ASCII)
                )
                s.getOutputStream().flush()
                val statusLine = s.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 403 for self-proxy CONNECT, got: $statusLine", statusLine.contains("403"))
            }
        } finally {
            openServer.stop()
            doh.close()
            scope.cancel()
        }
    }

    @Test
    fun auditCryptoEngine_encryptsProxySecretAndCsvEscapesLeadingWhitespaceFormulas() {
        val secret = "MyHotspot#Pass2026"
        val encrypted = AuditCryptoEngine.encryptSecret(secret)
        assertTrue(encrypted.startsWith("sec_v1:"))
        assertTrue(!encrypted.contains(secret))
        assertEquals(secret, AuditCryptoEngine.decryptSecret(encrypted))
        assertEquals("legacy-plain", AuditCryptoEngine.decryptSecret("legacy-plain"))
        assertEquals("", AuditCryptoEngine.decryptSecret(""))

        // Hardened CSV formula escaping covers tabs and leading spaces before =/+/-/@
        assertEquals("\"'=CMD|' /C calc'!A0\"", AuditLogRepository.csvEscape("=CMD|' /C calc'!A0"))
        assertEquals("\"'\t=SUM(A1:A2)\"", AuditLogRepository.csvEscape("\t=SUM(A1:A2)"))
        assertEquals("\"'  +1+1\"", AuditLogRepository.csvEscape("  +1+1"))
        assertEquals("\"safe.domain.com\"", AuditLogRepository.csvEscape("safe.domain.com"))
    }

    @Test
    fun adaptiveLayoutSpec_adaptsNavigationColumnsAndPanesAcrossOrientationsAndSizes() {
        // 1. Compact phone portrait (360 x 800)
        val phonePortrait = AdaptiveLayoutSpec.resolve(
            widthSizeClass = WindowWidthSizeClass.Compact,
            heightSizeClass = WindowHeightSizeClass.Medium,
            availableWidth = 360.dp,
            availableHeight = 800.dp
        )
        assertFalse(phonePortrait.isLandscape)
        assertEquals(AdaptiveNavigationType.BOTTOM_BAR, phonePortrait.navigationType)
        assertFalse(phonePortrait.useCompactTopBar)
        assertFalse(phonePortrait.useTwoPaneLayout)
        assertEquals(1, phonePortrait.cardColumns)
        assertEquals(2, phonePortrait.actionButtonsPerRow)
        assertEquals(16.dp, phonePortrait.horizontalPadding)

        // 2. Phone landscape (800 x 360) -> Medium width + Compact height
        val phoneLandscape = AdaptiveLayoutSpec.resolve(
            widthSizeClass = WindowWidthSizeClass.Medium,
            heightSizeClass = WindowHeightSizeClass.Compact,
            availableWidth = 800.dp,
            availableHeight = 360.dp
        )
        assertTrue(phoneLandscape.isLandscape)
        assertEquals(AdaptiveNavigationType.NAVIGATION_RAIL, phoneLandscape.navigationType)
        assertTrue(phoneLandscape.useCompactTopBar)
        assertTrue(phoneLandscape.useTwoPaneLayout)
        assertEquals(2, phoneLandscape.cardColumns)
        assertEquals(4, phoneLandscape.actionButtonsPerRow)

        // 3. Foldable / small tablet portrait (700 x 920) -> Medium width + Expanded height
        val foldablePortrait = AdaptiveLayoutSpec.resolve(
            widthSizeClass = WindowWidthSizeClass.Medium,
            heightSizeClass = WindowHeightSizeClass.Expanded,
            availableWidth = 700.dp,
            availableHeight = 920.dp
        )
        assertFalse(foldablePortrait.isLandscape)
        assertEquals(AdaptiveNavigationType.NAVIGATION_RAIL, foldablePortrait.navigationType)
        assertFalse(foldablePortrait.useCompactTopBar)
        assertFalse(foldablePortrait.useTwoPaneLayout)
        assertEquals(2, foldablePortrait.cardColumns)
        assertEquals(4, foldablePortrait.actionButtonsPerRow)
        assertEquals(20.dp, foldablePortrait.horizontalPadding)

        // 4. Tablet / unfolded landscape (1100 x 720) -> Expanded width + Medium height
        val tabletLandscape = AdaptiveLayoutSpec.resolve(
            widthSizeClass = WindowWidthSizeClass.Expanded,
            heightSizeClass = WindowHeightSizeClass.Medium,
            availableWidth = 1100.dp,
            availableHeight = 720.dp
        )
        assertTrue(tabletLandscape.isLandscape)
        assertEquals(AdaptiveNavigationType.PERMANENT_DRAWER, tabletLandscape.navigationType)
        assertFalse(tabletLandscape.useCompactTopBar)
        assertTrue(tabletLandscape.useTwoPaneLayout)
        assertEquals(2, tabletLandscape.cardColumns)
        assertEquals(4, tabletLandscape.actionButtonsPerRow)
        assertEquals(24.dp, tabletLandscape.horizontalPadding)

        // 5. Multi-window narrow split (420 x 720) degrades cleanly even if window class reports Expanded
        val narrowSplit = AdaptiveLayoutSpec.resolve(
            widthSizeClass = WindowWidthSizeClass.Expanded,
            heightSizeClass = WindowHeightSizeClass.Medium,
            availableWidth = 420.dp,
            availableHeight = 720.dp
        )
        assertEquals(WindowWidthSizeClass.Compact, narrowSplit.widthSizeClass)
        assertEquals(AdaptiveNavigationType.BOTTOM_BAR, narrowSplit.navigationType)
        assertFalse(narrowSplit.useTwoPaneLayout)
        assertEquals(1, narrowSplit.cardColumns)
    }

    @Test
    fun dnsPacketParser_handlesTruncatedHighAnCountAndRejectsCyclicPointers() {
        // 1. Truncated DNS response claiming 65,535 answers must exit immediately in O(1) without spinning
        val truncatedPacket = byteArrayOf(
            0x12, 0x34, // TX ID
            0x81.toByte(), 0x80.toByte(), // Response, NOERROR
            0x00, 0x00, // QDCOUNT = 0
            0xFF.toByte(), 0xFF.toByte(), // ANCOUNT = 65535 (malformed/truncated)
            0x00, 0x00, // NSCOUNT = 0
            0x00, 0x00, // ARCOUNT = 0
            0x03, 'a'.code.toByte() // truncated label
        )
        val parsed = DnsPacketParser.parseResponse(truncatedPacket)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.answers.size)

        // 2. Cyclic DNS compression pointer (offset 12 points back to offset 12) must be rejected cleanly
        val cyclicQuery = byteArrayOf(
            0xAB.toByte(), 0xCD.toByte(),
            0x01, 0x00,
            0x00, 0x01, // QDCOUNT = 1
            0x00, 0x00,
            0x00, 0x00,
            0x00, 0x00,
            0xC0.toByte(), 0x0C, // Pointer to offset 12 (self-loop!)
            0x00, 0x01, // TYPE A
            0x00, 0x01  // CLASS IN
        )
        assertNull(DnsPacketParser.parseQuery(cyclicQuery))
    }

    @Test
    fun telemetryStore_zerosRatesOnStopAndRefreshesMetadataWithoutDrainingInterval() {
        val ip = "192.168.43.88"
        com.example.network.GatewayTelemetryStore.setStatus(com.example.model.GatewayStatus.RUNNING)
        com.example.network.GatewayTelemetryStore.onConnectionOpened(
            clientIp = ip,
            protocol = com.example.model.ProtocolType.HTTPS,
            target = "example.com:443",
            connectLatencyMs = 15L
        )
        com.example.network.GatewayTelemetryStore.recordBytes(ip, upBytes = 4096L, downBytes = 8192L)

        // Refreshing client metadata (e.g. manual MAC bind) must NOT drain interval bytes
        com.example.network.NeighborArpResolver.bindManualMac(ip, "AA:BB:CC:11:22:33")
        com.example.network.GatewayTelemetryStore.refreshClientMetadata()
        val afterMetaRefresh = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == ip }
        assertNotNull(afterMetaRefresh)
        assertEquals("AA:BB:CC:11:22:33", afterMetaRefresh!!.macAddress)

        // Next 1-second tick still observes the full undrained 4096 / 8192 byte interval
        com.example.network.GatewayTelemetryStore.publishSecondTick()
        val afterTick = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == ip }
        assertNotNull(afterTick)
        assertEquals(4096L, afterTick!!.currentUpBps)
        assertEquals(8192L, afterTick.currentDownBps)

        // Stopping gateway must zero live rates and active connection counts immediately
        com.example.network.GatewayTelemetryStore.setStatus(
            status = com.example.model.GatewayStatus.STOPPED,
            httpRunning = false,
            socksRunning = false,
            dnsRunning = false
        )
        val stopped = com.example.network.GatewayTelemetryStore.telemetry.value
        assertEquals(0, stopped.activeConnections)
        assertEquals(0L, stopped.currentUpBps)
        assertEquals(0L, stopped.currentDownBps)
        val stoppedClient = stopped.clients.firstOrNull { it.ipAddress == ip }
        assertNotNull(stoppedClient)
        assertEquals(0, stoppedClient!!.activeConnections)
        assertEquals(0L, stoppedClient.currentDownBps)
    }

    @Test
    fun socks5Proxy_blocksSelfProxyLanIpLoopAndReportsHealth() = runBlocking {
        val port = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val config = GatewayConfig(
            httpEnabled = true,
            httpPort = 8080,
            socksEnabled = true,
            socksPort = port,
            loopbackIsolationEnabled = true
        )
        val doh = DohResolver()
        val server = Socks5ProxyServer(
            dohResolver = doh,
            configProvider = { config },
            isVpnAllowed = { true },
            preferredLanIpProvider = { "192.168.43.1" }
        )
        assertFalse(server.isHealthy())
        server.start(scope, "127.0.0.1", port)
        try {
            assertTrue(server.isHealthy())
            Socket("127.0.0.1", port).use { s ->
                s.soTimeout = 3000
                val out = s.getOutputStream()
                val input = DataInputStream(s.getInputStream())

                // Greeting: VER=5, NMETHODS=1, NO AUTH
                out.write(byteArrayOf(0x05, 0x01, 0x00))
                out.flush()
                assertEquals(0x05, input.readUnsignedByte())
                assertEquals(0x00, input.readUnsignedByte())

                // CONNECT 192.168.43.1:8080 (own LAN HTTP proxy port) -> must be rejected (REP=0x02)
                out.write(
                    byteArrayOf(
                        0x05, 0x01, 0x00, 0x01,
                        192.toByte(), 168.toByte(), 43, 1,
                        (8080 ushr 8).toByte(), (8080 and 0xFF).toByte()
                    )
                )
                out.flush()
                val reply = ByteArray(10)
                input.readFully(reply)
                assertEquals(0x05.toByte(), reply[0])
                assertEquals(0x02.toByte(), reply[1])
            }
        } finally {
            server.stop()
            assertFalse(server.isHealthy())
            doh.close()
            scope.cancel()
        }
    }

    @Test
    fun fairQosScheduler_allowsFullSpeedSingleClientAndProtectsNeighborFloorAndFastLane() {
        FairQosScheduler.resetForTest()
        try {
            var now = 10_000L
            FairQosScheduler.clockMillisProvider = { now }
            FairQosScheduler.configure(
                enabled = true,
                profile = ThroughputProfile.MAX_THROUGHPUT,
                priorities = emptyMap()
            )

            // 1. Single active bulk client -> FULL_SPEED, 0 ms delay, full 64 KB slab
            val clientA = "192.168.43.10"
            val clientB = "192.168.43.20"
            FairQosScheduler.onBytesTransferred(clientA, 512 * 1024)
            val soloDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientA,
                streamTotalBytes = 128 * 1024L,
                lastChunkBytes = 64 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(ClientQosLane.FULL_SPEED, soloDecision.lane)
            assertEquals(0L, soloDecision.delayMs)
            assertEquals(64 * 1024, soloDecision.allowedChunkBytes)

            // 2. Interactive Fast-Lane (small packet <= 4 KB or stream < 32 KB) always gets 0 ms FAST_LANE
            val fastPacketDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientB,
                streamTotalBytes = 128 * 1024L,
                lastChunkBytes = 1024,
                requestedChunkBytes = 16 * 1024
            )
            assertEquals(ClientQosLane.FAST_LANE, fastPacketDecision.lane)
            assertTrue(fastPacketDecision.isFastLane)
            assertEquals(0L, fastPacketDecision.delayMs)

            val newStreamDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientB,
                streamTotalBytes = 8 * 1024L,
                lastChunkBytes = 8 * 1024,
                requestedChunkBytes = 16 * 1024
            )
            assertEquals(ClientQosLane.FAST_LANE, newStreamDecision.lane)
            assertTrue(newStreamDecision.isFastLane)
            assertEquals(0L, newStreamDecision.delayMs)

            // 3. Multi-client contention: Client A saturates (2 MB), Client B light (32 KB)
            //    Client B gets RESERVED_FLOOR at 0 ms, while Client A is PACED with 16 KB slices
            FairQosScheduler.onBytesTransferred(clientA, 2 * 1024 * 1024)
            FairQosScheduler.onBytesTransferred(clientB, 32 * 1024)

            val neighborDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientB,
                streamTotalBytes = 64 * 1024L,
                lastChunkBytes = 16 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(ClientQosLane.RESERVED_FLOOR, neighborDecision.lane)
            assertEquals(0L, neighborDecision.delayMs)
            assertEquals(64 * 1024, neighborDecision.allowedChunkBytes)

            val heavyDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientA,
                streamTotalBytes = 512 * 1024L,
                lastChunkBytes = 64 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(ClientQosLane.PACED, heavyDecision.lane)
            assertTrue("Expected non-zero micro-pacing delay", heavyDecision.delayMs > 0L)
            assertEquals(FairQosScheduler.PACED_CHUNK_BYTES, heavyDecision.allowedChunkBytes)

            // 4. Priority weights: HIGH priority client beats LOW priority client under equal load
            now += 1_000L // advance > 3 windows to clear prior rates
            FairQosScheduler.configure(
                enabled = true,
                profile = ThroughputProfile.MAX_THROUGHPUT,
                priorities = mapOf(
                    clientA to ClientPriority.LOW,
                    clientB to ClientPriority.HIGH
                )
            )
            FairQosScheduler.onBytesTransferred(clientA, 500 * 1024)
            FairQosScheduler.onBytesTransferred(clientB, 500 * 1024)

            val highPriorityDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientB,
                streamTotalBytes = 256 * 1024L,
                lastChunkBytes = 32 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(0L, highPriorityDecision.delayMs)
            assertEquals(ClientQosLane.FULL_SPEED, highPriorityDecision.lane)

            val lowPriorityDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientA,
                streamTotalBytes = 256 * 1024L,
                lastChunkBytes = 32 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(ClientQosLane.PACED, lowPriorityDecision.lane)
            assertTrue(lowPriorityDecision.delayMs >= 8L)

            // 5. QoS disabled bypasses pacing immediately
            FairQosScheduler.configure(
                enabled = false,
                profile = ThroughputProfile.MAX_THROUGHPUT,
                priorities = mapOf(clientA to ClientPriority.LOW, clientB to ClientPriority.HIGH)
            )
            val bypassedDecision = FairQosScheduler.evaluateBeforeRead(
                clientIp = clientA,
                streamTotalBytes = 256 * 1024L,
                lastChunkBytes = 64 * 1024,
                requestedChunkBytes = 64 * 1024
            )
            assertEquals(ClientQosLane.FULL_SPEED, bypassedDecision.lane)
            assertEquals(0L, bypassedDecision.delayMs)
            assertEquals(64 * 1024, bypassedDecision.allowedChunkBytes)
        } finally {
            FairQosScheduler.resetForTest()
        }
    }

    @Test
    fun clientConnectionQuotaManager_allowsBurstUpTo75PercentWhileReservingSlotsForNeighbors() {
        val quota = ClientConnectionQuotaManager(
            maxTotalSlots = 40,
            reservedNeighborPercent = 25,
            guaranteedFloorPerClient = 8
        )
        val clientA = "192.168.43.11"
        val clientB = "192.168.43.22"

        // Single Normal client can burst up to 75% (30 slots), leaving 25% (10 slots) reserved
        var acquiredA = 0
        repeat(40) {
            if (quota.tryAcquire(clientA, ClientPriority.NORMAL, qosEnabled = true)) {
                acquiredA++
            }
        }
        assertEquals(30, acquiredA)
        assertEquals(30, quota.activeForClient(clientA))

        // Neighboring device immediately gets its guaranteed reserved slots without 503 starvation
        var acquiredB = 0
        repeat(10) {
            if (quota.tryAcquire(clientB, ClientPriority.NORMAL, qosEnabled = true)) {
                acquiredB++
            }
        }
        assertEquals(10, acquiredB)
        assertEquals(40, quota.activeTotal())

        // Releasing slots accurately updates counters
        repeat(10) { quota.release(clientA) }
        assertEquals(20, quota.activeForClient(clientA))
        assertEquals(30, quota.activeTotal())

        quota.reset()
        assertEquals(0, quota.activeTotal())
    }

    @Test
    fun relayBackpressureController_isolatesHeavyOffenderAndExemptsFastLaneAndLightNeighbor() = runBlocking {
        RelayBackpressureController.resetForTest()
        try {
            RelayBackpressureController.heapPercentProvider = { 25 }
            RelayBackpressureController.configureBudgetBytes(256 * 1024L) // soft ~166 KB, hard ~230 KB

            val heavyClient = "192.168.43.50"
            val lightClient = "192.168.43.51"

            // Heavy client pushes global utilization to 160 KB (next 16 KB crosses 166.4 KB soft threshold)
            val heldHeavy = mutableListOf<RelayBackpressureController.ReadPermit>()
            repeat(10) {
                heldHeavy.add(
                    RelayBackpressureController.acquireReadBudget(
                        requestedBytes = 16 * 1024,
                        clientIp = heavyClient,
                        isFastLane = false
                    )
                )
            }

            // 1. Light neighbor is below its fair slice -> exempt from soft throttle (NORMAL, 0 ms)
            val lightPermit = RelayBackpressureController.acquireReadBudget(
                requestedBytes = 16 * 1024,
                clientIp = lightClient,
                isFastLane = false
            )
            assertEquals(BackpressureLevel.NORMAL, lightPermit.level)
            assertEquals(0L, lightPermit.waitedMs)
            assertEquals(16 * 1024, lightPermit.allowedChunkBytes)

            // 2. Fast-lane interactive read also bypasses soft pressure at 0 ms
            val fastPermit = RelayBackpressureController.acquireReadBudget(
                requestedBytes = 4 * 1024,
                clientIp = lightClient,
                isFastLane = true
            )
            assertEquals(BackpressureLevel.NORMAL, fastPermit.level)
            assertEquals(0L, fastPermit.waitedMs)

            // 3. Heavy offender attempting another read gets SOFT_THROTTLE
            val offenderPermit = RelayBackpressureController.acquireReadBudget(
                requestedBytes = 16 * 1024,
                clientIp = heavyClient,
                isFastLane = false
            )
            assertEquals(BackpressureLevel.SOFT_THROTTLE, offenderPermit.level)
            assertTrue(offenderPermit.waitedMs > 0L)

            // Clean up all reserved permits
            RelayBackpressureController.releaseWriteBudget(offenderPermit.reservedBytes, heavyClient)
            RelayBackpressureController.releaseWriteBudget(fastPermit.reservedBytes, lightClient)
            RelayBackpressureController.releaseWriteBudget(lightPermit.reservedBytes, lightClient)
            heldHeavy.forEach { RelayBackpressureController.releaseWriteBudget(it.reservedBytes, heavyClient) }
            assertEquals(0L, RelayBackpressureController.stats().inFlightBytes)
        } finally {
            RelayBackpressureController.resetForTest()
        }
    }

    @Test
    fun socketRelayEngine_promotesBulkStreamsTo64KbSlabsInMaxThroughputProfile() = runBlocking {
        RelayBufferPool.trimTo(0)
        RelayBackpressureController.resetForTest()
        FairQosScheduler.resetForTest()
        try {
            RelayBackpressureController.heapPercentProvider = { 20 }
            SocketRelayEngine.configureProfile(ThroughputProfile.MAX_THROUGHPUT)
            assertEquals(256 * 1024, SocketRelayEngine.currentSocketBufferBytes())

            // Transfer 192 KB (> 64 KB promotion threshold) and verify byte integrity + 64 KB bulk pool release
            val payload = ByteArray(192 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
            val out = ByteArrayOutputStream()
            var counted = 0L
            SocketRelayEngine.pumpStream(
                input = ByteArrayInputStream(payload),
                output = out,
                clientIp = "192.168.43.90"
            ) { n ->
                counted += n
            }

            assertEquals(payload.size.toLong(), counted)
            assertArrayEquals(payload, out.toByteArray())
            assertTrue(
                "Expected sustained bulk stream to promote to 64 KB slab and return it to bulk pool",
                RelayBufferPool.stats().bulkAvailable >= 1
            )
        } finally {
            RelayBufferPool.trimTo(0)
            RelayBackpressureController.resetForTest()
            FairQosScheduler.resetForTest()
        }
    }

    @Test
    fun deviceMetadataClassifier_identifiesDeviceTypesVendorsSignalStrengthAndSubnets() {
        // 1. IEEE OUI vendor lookup + locally administered private MAC detection
        assertEquals("Apple", DeviceMetadataClassifier.lookupVendorFromMac("F0:18:98:11:22:33"))
        assertEquals("Raspberry Pi", DeviceMetadataClassifier.lookupVendorFromMac("dc-a6-32-aa-bb-cc"))
        assertEquals("Espressif", DeviceMetadataClassifier.lookupVendorFromMac("24:0A:C4:00:11:22"))
        assertEquals("Private MAC", DeviceMetadataClassifier.lookupVendorFromMac("DA:A1:19:00:11:22"))

        // 2. Multi-signal device type classification
        assertEquals(
            NetworkDeviceType.ROUTER,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.1",
                openPorts = setOf(53, 80),
                gatewayIp = "192.168.43.1"
            )
        )
        assertEquals(
            NetworkDeviceType.SMARTPHONE,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.25",
                openPorts = setOf(62078),
                vendorName = "Apple"
            )
        )
        assertEquals(
            NetworkDeviceType.TABLET,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.26",
                hostname = "iPad-Air",
                vendorName = "Apple"
            )
        )
        assertEquals(
            NetworkDeviceType.SMART_TV,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.30",
                openPorts = setOf(8008, 8009),
                mdnsServices = setOf("_googlecast._tcp.")
            )
        )
        assertEquals(
            NetworkDeviceType.PRINTER,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.40",
                openPorts = setOf(631),
                vendorName = "HP"
            )
        )
        assertEquals(
            NetworkDeviceType.LAPTOP,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.45",
                hostname = "MacBook-Pro",
                openPorts = setOf(445)
            )
        )
        assertEquals(
            NetworkDeviceType.IOT,
            DeviceMetadataClassifier.classifyDeviceType(
                ipAddress = "192.168.43.60",
                vendorName = "Espressif"
            )
        )

        // 3. Signal strength estimation from real probe RTT + host RSSI
        val (excellentDbm, excellentLevel) = DeviceMetadataClassifier.estimateSignalStrength(
            rttMs = 2L,
            jitterMs = 1L,
            isLocalHotspot = true
        )
        assertNotNull(excellentDbm)
        assertEquals(SignalStrengthLevel.EXCELLENT, excellentLevel)

        val (weakDbm, weakLevel) = DeviceMetadataClassifier.estimateSignalStrength(
            rttMs = 95L,
            jitterMs = 28L,
            hostWifiRssiDbm = -74
        )
        assertNotNull(weakDbm)
        assertEquals(SignalStrengthLevel.WEAK, weakLevel)
        assertTrue(excellentDbm!! > weakDbm!!)

        // 4. Bounded IPv4 subnet enumeration excludes network, broadcast, and local host IP
        val hosts24 = DeviceMetadataClassifier.enumerateSubnetHosts("192.168.43.1", 24)
        assertEquals(253, hosts24.size)
        assertFalse(hosts24.contains("192.168.43.0"))
        assertFalse(hosts24.contains("192.168.43.1"))
        assertFalse(hosts24.contains("192.168.43.255"))
        assertTrue(hosts24.contains("192.168.43.2"))
        assertTrue(hosts24.contains("192.168.43.254"))

        // Large /16 network clamps cleanly to the enclosing /24 block
        val hosts16 = DeviceMetadataClassifier.enumerateSubnetHosts("10.0.5.12", 16)
        assertEquals(253, hosts16.size)
        assertEquals("10.0.5.0/24", DeviceMetadataClassifier.formatSubnetCidr("10.0.5.12", 16))
    }

    @Test
    fun telemetryStore_mergesDiscoveredNodesWithLiveProxyTrafficWithoutDataLoss() {
        val nodeIp = "192.168.43.144"
        com.example.network.GatewayTelemetryStore.upsertDiscoveredNode(
            ipAddress = nodeIp,
            macAddress = "F0:18:98:AA:BB:CC",
            hostname = "Studio-MacBook",
            vendorName = "Apple",
            deviceType = NetworkDeviceType.LAPTOP,
            estimatedSignalDbm = -51,
            signalStrength = SignalStrengthLevel.EXCELLENT,
            probeLatencyMs = 3L,
            openServiceHints = setOf("SMB", "SSH"),
            discoverySource = DiscoverySource.LAN_SCAN
        )

        val discovered = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == nodeIp }
        assertNotNull(discovered)
        assertEquals(com.example.model.ClientConnectionStatus.DISCOVERED, discovered!!.connectionStatus)
        assertEquals("Studio-MacBook", discovered.hostname)
        assertEquals("Apple", discovered.vendorName)
        assertEquals(NetworkDeviceType.LAPTOP, discovered.deviceType)
        assertEquals(-51, discovered.estimatedSignalDbm)
        assertEquals(SignalStrengthLevel.EXCELLENT, discovered.signalStrength)
        assertEquals(3L, discovered.probeLatencyMs)
        assertTrue(discovered.openServiceHints.contains("SSH"))

        // When the same node routes traffic through RelayGate, discovery metadata stays intact
        com.example.network.GatewayTelemetryStore.onConnectionOpened(
            clientIp = nodeIp,
            protocol = com.example.model.ProtocolType.HTTPS,
            target = "github.com:443",
            connectLatencyMs = 12L
        )
        com.example.network.GatewayTelemetryStore.recordBytes(nodeIp, upBytes = 1024L, downBytes = 4096L)
        com.example.network.GatewayTelemetryStore.publishSecondTick()

        val activeNode = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == nodeIp }
        assertNotNull(activeNode)
        assertEquals(com.example.model.ClientConnectionStatus.ACTIVE, activeNode!!.connectionStatus)
        assertEquals(NetworkDeviceType.LAPTOP, activeNode.deviceType)
        assertEquals("Studio-MacBook", activeNode.hostname)
        assertEquals(4096L, activeNode.totalBytesDown)

        // Subsequent background scan updates signal strength without wiping proxy counters
        com.example.network.GatewayTelemetryStore.upsertDiscoveredNode(
            ipAddress = nodeIp,
            estimatedSignalDbm = -60,
            signalStrength = SignalStrengthLevel.GOOD,
            probeLatencyMs = 9L,
            discoverySource = DiscoverySource.LAN_SCAN
        )
        val updatedNode = com.example.network.GatewayTelemetryStore.telemetry.value.clients
            .firstOrNull { it.ipAddress == nodeIp }
        assertNotNull(updatedNode)
        assertEquals(-60, updatedNode!!.estimatedSignalDbm)
        assertEquals(SignalStrengthLevel.GOOD, updatedNode.signalStrength)
        assertEquals(4096L, updatedNode.totalBytesDown)
        assertEquals(1, updatedNode.activeConnections)

        com.example.network.GatewayTelemetryStore.onConnectionClosed(nodeIp)
    }

    @Test
    fun accessControlAndTelemetry_excludeLoopbackAndPreventWhitelistSelfBlockAndStaleActiveBadges() {
        // 1. Whitelist mode permits host's own bound LAN IP (for Diagnostics & Speed Test)
        //    while still blocking external non-whitelisted devices on the same subnet.
        val whitelistCfg = GatewayConfig(
            bindAddress = "192.168.43.1",
            accessControlMode = AccessControlMode.WHITELIST,
            accessRules = listOf(
                AccessControlRule("192.168.43.55", AccessAddressType.IP, AccessListType.WHITELIST)
            )
        )
        assertTrue(AccessControlEngine.evaluate("192.168.43.1", null, whitelistCfg).allowed)
        assertTrue(AccessControlEngine.evaluate("127.0.0.1", null, whitelistCfg).allowed)
        assertTrue(AccessControlEngine.evaluate("192.168.43.55", null, whitelistCfg).allowed)
        assertFalse(AccessControlEngine.evaluate("192.168.43.99", null, whitelistCfg).allowed)

        // 2. When Loopback Isolation is enabled, loopback IPs must never pollute the Connected Clients list
        GatewayTelemetryStore.loopbackIsolationEnabled = true
        try {
            GatewayTelemetryStore.onConnectionOpened("127.0.0.1", ProtocolType.HTTPS, "cloudflare.com:443", 5L)
            GatewayTelemetryStore.recordBytes("127.0.0.1", upBytes = 512L, downBytes = 1024L)
            GatewayTelemetryStore.onConnectionClosed("127.0.0.1")
            GatewayTelemetryStore.publishSecondTick()
            assertFalse(
                "Loopback 127.0.0.1 should not appear in Connected Clients",
                GatewayTelemetryStore.telemetry.value.clients.any { it.ipAddress == "127.0.0.1" }
            )
        } finally {
            GatewayTelemetryStore.loopbackIsolationEnabled = false
        }

        // 3. Stopping gateway transitions recently-seen proxy clients immediately from ACTIVE to IDLE
        val proxyClient = ConnectedClient(
            ipAddress = "192.168.43.201",
            activeConnections = 1,
            totalBytesUp = 2048L,
            totalBytesDown = 8192L,
            protocols = setOf(ProtocolType.HTTPS),
            lastHost = "example.com:443",
            lastSeenMillis = System.currentTimeMillis(),
            discoverySource = DiscoverySource.PROXY_TRAFFIC
        )
        assertEquals(ClientConnectionStatus.ACTIVE, proxyClient.effectiveConnectionStatus(gatewayRunning = true))
        assertEquals(ClientConnectionStatus.IDLE, proxyClient.effectiveConnectionStatus(gatewayRunning = false))

        // Passive LAN nodes remain DISCOVERED even when gateway is stopped
        val lanNode = ConnectedClient(
            ipAddress = "192.168.43.202",
            activeConnections = 0,
            totalBytesUp = 0L,
            totalBytesDown = 0L,
            protocols = emptySet(),
            lastHost = "",
            lastSeenMillis = System.currentTimeMillis(),
            discoverySource = DiscoverySource.LAN_SCAN
        )
        assertEquals(ClientConnectionStatus.DISCOVERED, lanNode.effectiveConnectionStatus(gatewayRunning = false))

        // 4. Privacy Shield blocked count stays isolated from Access Control / Kill Switch blocks
        GatewayTelemetryStore.publishSecondTick()
        val beforeTotal = GatewayTelemetryStore.telemetry.value.blockedCount
        val beforeShield = GatewayTelemetryStore.telemetry.value.privacyShieldBlockedCount
        GatewayTelemetryStore.addLog(
            clientIp = "192.168.43.201",
            protocol = ProtocolType.HTTPS,
            target = "example.com:443",
            detail = "Blocked by VPN Kill Switch",
            status = TrafficStatus.BLOCKED
        )
        GatewayTelemetryStore.addLog(
            clientIp = "192.168.43.201",
            protocol = ProtocolType.HTTPS,
            target = "doubleclick.net:443",
            detail = "Blocked by Privacy Shield",
            status = TrafficStatus.BLOCKED
        )
        GatewayTelemetryStore.publishSecondTick()
        assertEquals(beforeTotal + 2L, GatewayTelemetryStore.telemetry.value.blockedCount)
        assertEquals(beforeShield + 1L, GatewayTelemetryStore.telemetry.value.privacyShieldBlockedCount)
    }
}
