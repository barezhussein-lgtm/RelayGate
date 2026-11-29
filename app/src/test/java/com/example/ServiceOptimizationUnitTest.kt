package com.example

import com.example.model.BackpressureLevel
import com.example.model.ClientPriority
import com.example.model.ClientQosLane
import com.example.model.GatewayConfig
import com.example.model.ThroughputProfile
import com.example.network.DohResolver
import com.example.network.FairQosScheduler
import com.example.network.HttpHttpsProxyServer
import com.example.network.RelayBackpressureController
import com.example.network.SocketRelayEngine
import com.example.network.TunPacketRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ServiceOptimizationUnitTest {

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    @Test
    fun happyEyeballs_racesMultipleIpsAndCancelsSlowLoser() = runBlocking {
        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val acceptJob = launch(Dispatchers.IO) {
                runCatching {
                    server.accept().use { accepted ->
                        delay(200)
                        accepted.close()
                    }
                }
            }

            val closedSockets = CopyOnWriteArrayList<Socket>()
            val slowFirstIp = InetAddress.getByAddress("slow.example", byteArrayOf(192.toByte(), 0, 2, 1))
            val fastSecondIp = InetAddress.getByName("127.0.0.1")

            val result = SocketRelayEngine.connectHappyEyeballs(
                candidates = listOf(slowFirstIp, fastSecondIp),
                host = "cdn.example.com",
                port = port,
                socketFactory = {
                    val sock = object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {
                            val inet = (endpoint as? InetSocketAddress)?.address
                            if (inet?.hostAddress == "192.0.2.1") {
                                Thread.sleep(2_000)
                                throw IOException("simulated stalled first IP")
                            }
                            super.connect(endpoint, timeout)
                        }
                    }
                    sock to false
                },
                staggerDelayMs = 40L,
                multiCandidateTimeoutMs = 2_000,
                onSocketClosed = { closedSockets.add(it) }
            )

            assertEquals("127.0.0.1", result.connectedIp)
            assertTrue(result.socket.isConnected)
            result.socket.close()
            acceptJob.cancel()
            // Losing slow socket must have been closed when fast winner finished
            assertTrue(closedSockets.isNotEmpty())
        }
    }

    @Test
    fun happyEyeballs_allCandidatesFail_propagatesFailureAndClosesAllSockets() = runBlocking {
        val created = CopyOnWriteArrayList<Socket>()
        val closed = CopyOnWriteArrayList<Socket>()
        val c1 = InetAddress.getByName("127.0.0.1")
        val c2 = InetAddress.getByName("127.0.0.2")

        try {
            SocketRelayEngine.connectHappyEyeballs(
                candidates = listOf(c1, c2),
                host = "down.example.com",
                port = 1,
                socketFactory = {
                    object : Socket() {
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {
                            throw IOException("connection refused")
                        }
                    } to false
                },
                staggerDelayMs = 10L,
                multiCandidateTimeoutMs = 500,
                onSocketCreated = { created.add(it) },
                onSocketClosed = { closed.add(it) }
            )
            fail("Expected IOException when all candidates fail")
        } catch (expected: IOException) {
            assertTrue(expected.message?.contains("refused") == true)
        }
        assertEquals(2, created.size)
        assertEquals(2, closed.size)
    }

    @Test
    fun httpConnect_forwardsPipelinedInitialBytesWithoutBufferedInputStream() = runBlocking {
        val targetServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val proxyPort = findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val server = HttpHttpsProxyServer(
            dohResolver = DohResolver(),
            configProvider = {
                GatewayConfig(
                    httpPort = proxyPort,
                    proxyDnsViaDoh = false,
                    loopbackIsolationEnabled = false
                )
            },
            preferredLanIpProvider = { "127.0.0.1" },
            isVpnAllowed = { true }
        )
        server.start(scope, "127.0.0.1", proxyPort)
        try {
            val receivedAtOrigin = ByteArray(16)
            val originJob = launch(Dispatchers.IO) {
                targetServer.accept().use { remote ->
                    remote.soTimeout = 3000
                    val inp = remote.getInputStream()
                    var offset = 0
                    while (offset < receivedAtOrigin.size) {
                        val n = inp.read(receivedAtOrigin, offset, receivedAtOrigin.size - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    remote.getOutputStream().write("ECHO-OK".toByteArray(Charsets.US_ASCII))
                    remote.getOutputStream().flush()
                }
            }

            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 3000
                val payload = "PIPELINED-HELLO!"
                // Send CONNECT headers + pipelined payload in a SINGLE write burst
                val requestAndPipelined = (
                    "CONNECT 127.0.0.1:${targetServer.localPort} HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:${targetServer.localPort}\r\n\r\n" +
                        payload
                    ).toByteArray(Charsets.US_ASCII)
                client.getOutputStream().write(requestAndPipelined)
                client.getOutputStream().flush()

                val respBuf = ByteArray(512)
                var totalRead = 0
                val inp = client.getInputStream()
                while (totalRead < respBuf.size) {
                    val n = inp.read(respBuf, totalRead, respBuf.size - totalRead)
                    if (n <= 0) break
                    totalRead += n
                    val text = String(respBuf, 0, totalRead, Charsets.US_ASCII)
                    if (text.contains("ECHO-OK")) break
                }
                val text = String(respBuf, 0, totalRead, Charsets.US_ASCII)
                assertTrue(text.contains("200 Connection Established"))
                assertTrue(text.contains("ECHO-OK"))
            }

            originJob.join()
            assertEquals("PIPELINED-HELLO!", String(receivedAtOrigin, Charsets.US_ASCII))
        } finally {
            server.stop()
            targetServer.close()
            scope.cancel()
        }
    }

    @Test
    fun socketRelayEngine_cachedCustomBlocklistUpdatesCorrectly() {
        val listA = setOf(" Ads.Example.COM ", "tracker.test.")
        val cfgA = GatewayConfig(adTrackerShieldEnabled = false, customBlockedDomains = listA)
        assertTrue(SocketRelayEngine.isDomainBlocked("sub.ads.example.com", cfgA))
        assertTrue(SocketRelayEngine.isDomainBlocked("tracker.test", cfgA))
        assertFalse(SocketRelayEngine.isDomainBlocked("clean.org", cfgA))

        val listB = setOf("other.blocked.org")
        val cfgB = cfgA.copy(customBlockedDomains = listB)
        assertFalse(SocketRelayEngine.isDomainBlocked("sub.ads.example.com", cfgB))
        assertTrue(SocketRelayEngine.isDomainBlocked("api.other.blocked.org", cfgB))
    }

    @Test
    fun fairQosScheduler_singlePassPacesHeavyOffenderAndPrunesWhenForced() {
        FairQosScheduler.resetForTest()
        var now = 1_000_000L
        FairQosScheduler.clockMillisProvider = { now }
        FairQosScheduler.configure(
            enabled = true,
            profile = ThroughputProfile.MAX_THROUGHPUT,
            priorities = mapOf(
                "192.168.49.10" to ClientPriority.NORMAL,
                "192.168.49.11" to ClientPriority.HIGH
            )
        )

        // Single active client => O(1) FULL_SPEED
        FairQosScheduler.onBytesTransferred("192.168.49.10", 2_000_000)
        val singleDecision = FairQosScheduler.evaluateBeforeRead(
            clientIp = "192.168.49.10",
            streamTotalBytes = 512 * 1024L,
            lastChunkBytes = 64 * 1024,
            requestedChunkBytes = 64 * 1024
        )
        assertEquals(ClientQosLane.FULL_SPEED, singleDecision.lane)
        assertEquals(0L, singleDecision.delayMs)

        // Second high-priority client starts light traffic -> heavy client gets PACED, light client protected
        FairQosScheduler.onBytesTransferred("192.168.49.11", 8 * 1024)
        val heavyDecision = FairQosScheduler.evaluateBeforeRead(
            clientIp = "192.168.49.10",
            streamTotalBytes = 512 * 1024L,
            lastChunkBytes = 64 * 1024,
            requestedChunkBytes = 64 * 1024
        )
        assertEquals(ClientQosLane.PACED, heavyDecision.lane)
        assertTrue(heavyDecision.delayMs > 0L)

        val protectedDecision = FairQosScheduler.evaluateBeforeRead(
            clientIp = "192.168.49.11",
            streamTotalBytes = 128 * 1024L,
            lastChunkBytes = 32 * 1024,
            requestedChunkBytes = 64 * 1024
        )
        assertEquals(ClientQosLane.RESERVED_FLOOR, protectedDecision.lane)
        assertEquals(0L, protectedDecision.delayMs)

        // Advance time past 60s idle threshold and verify forced pruning clears stale entries
        now += 70_000L
        FairQosScheduler.pruneIdleClients(force = true)
        assertEquals(ClientQosLane.IDLE, FairQosScheduler.clientLane("192.168.49.10"))
        FairQosScheduler.resetForTest()
    }

    @Test
    fun relayBackpressureController_customHeapProviderBypassesCacheAndNormalReleaseFastPath() = runBlocking {
        RelayBackpressureController.resetForTest()
        val calls = AtomicInteger(0)
        var simulatedHeap = 30
        RelayBackpressureController.heapPercentProvider = {
            calls.incrementAndGet()
            simulatedHeap
        }

        val permit1 = RelayBackpressureController.acquireReadBudget(16 * 1024, "192.168.49.2")
        assertEquals(BackpressureLevel.NORMAL, permit1.level)
        val callsAfterAcquire = calls.get()
        // Releasing while already NORMAL should skip redundant heap probe
        RelayBackpressureController.releaseWriteBudget(permit1.reservedBytes, "192.168.49.2")
        assertEquals(callsAfterAcquire, calls.get())

        // Raising simulated heap immediately reflects without stale TTL
        simulatedHeap = 88
        val stats = RelayBackpressureController.stats()
        assertEquals(BackpressureLevel.HARD_PAUSE, stats.level)
        assertTrue(calls.get() > callsAfterAcquire)

        RelayBackpressureController.resetForTest()
    }

    @Test
    fun dohResolver_ipLiteralsResolveWithoutNetworkCall() = runBlocking {
        val resolver = DohResolver()
        val ipv4 = resolver.resolveHostAddresses("1.1.1.1", strictDoh = true)
        assertEquals(listOf("1.1.1.1"), ipv4.map { it.hostAddress })

        val ipv6 = resolver.resolveHostAddresses("[::1]", strictDoh = true)
        assertEquals(1, ipv6.size)
        assertTrue(ipv6[0].isLoopbackAddress)
    }

    @Test
    fun tunPacketRelay_rawTcpHandlerHandlesRstAndDuplicateSynSafely() {
        val relay = TunPacketRelay(
            hostIp = "192.168.49.1",
            hostSocksPort = 1080,
            hostDnsPort = 5353,
            protectDatagram = { true },
            protectSocket = { true },
            onBytesTransferred = { _, _ -> },
            onDnsForwarded = {},
            onTcpStreamOpened = {}
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val synPacket = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = byteArrayOf(10, 0, 0, 2),
                dstIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34),
                srcPort = 54321,
                dstPort = 443,
                seqNum = 1000L,
                ackNum = 0L,
                flags = TunPacketRelay.TCP_SYN,
                windowSize = 65535
            )
            relay.handleTcpPacketRaw(scope, synPacket, synPacket.size)
            assertEquals(1, relay.activeSessionCount())

            // Duplicate SYN with same initialClientSeq must keep the active session alive
            relay.handleTcpPacketRaw(scope, synPacket, synPacket.size)
            assertEquals(1, relay.activeSessionCount())

            // RST tears down the session cleanly without extra allocations
            val rstPacket = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = byteArrayOf(10, 0, 0, 2),
                dstIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34),
                srcPort = 54321,
                dstPort = 443,
                seqNum = 1001L,
                ackNum = 0L,
                flags = TunPacketRelay.TCP_RST
            )
            relay.handleTcpPacketRaw(scope, rstPacket, rstPacket.size)
            assertEquals(0, relay.activeSessionCount())
        } finally {
            relay.stopAllSessions()
            scope.cancel()
        }
    }
}
