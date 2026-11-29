package com.example

import android.content.ComponentCallbacks2
import com.example.model.DiscoveredRelayHost
import com.example.model.GatewayConfig
import com.example.model.HostDiscoverySource
import com.example.model.ThroughputProfile
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import com.example.network.DnsPacketParser
import com.example.network.DohResolver
import com.example.network.DomainRoutingEngine
import com.example.network.FairQosScheduler
import com.example.network.HttpHttpsProxyServer
import com.example.network.LocalNetworkScanner
import com.example.network.MemoryHealthMonitor
import com.example.network.ProxySecurityGuard
import com.example.network.RelayHostDiscovery
import com.example.network.SpeedTestEngine
import com.example.network.ZeroConfigAutoDetectEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

class AppAuditRegressionUnitTest {

    @Test
    fun allocationFreeIpv4ValidationAndPrivateLanRanges() {
        // Valid IPv4 literals
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("0.0.0.0"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("255.255.255.255"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("192.168.49.1"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("10.0.0.1"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("172.16.0.1"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal("172.31.255.254"))

        // Malformed IPv4 literals
        assertFalse(ProxySecurityGuard.isValidIpv4Literal(""))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("256.0.0.1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168.1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168.1.1.1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168.1."))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal(".192.168.1.1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168..1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168.1.a"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168. 1.1"))
        assertFalse(ProxySecurityGuard.isValidIpv4Literal("192.168.0001.1"))
        assertTrue(ProxySecurityGuard.isValidIpv4Literal(" 192.168.1.1 "))

        // RFC 1918 private LAN classification
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("10.0.0.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("10.255.255.254"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("172.16.0.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("172.31.255.254"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("192.168.0.1"))
        assertTrue(ProxySecurityGuard.isPrivateLanIpv4("192.168.49.1"))

        // Non-private ranges rejected
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("172.15.255.255"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("172.32.0.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("127.0.0.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("169.254.1.1"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("8.8.8.8"))
        assertFalse(ProxySecurityGuard.isPrivateLanIpv4("192.169.1.1"))
    }

    @Suppress("DEPRECATION")
    @Test
    fun memoryHealthMonitorDoesNotAggressivelyWipeOnUiHidden() {
        // TRIM_MEMORY_UI_HIDDEN (20) must map to light trim (false), NOT aggressive (true)
        assertEquals(false, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertEquals(false, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertEquals(false, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertEquals(false, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_MODERATE))

        // Critical/Complete levels must trigger aggressive trim (true)
        assertEquals(true, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertEquals(true, MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))

        // Running moderate should not trigger trim
        assertNull(MemoryHealthMonitor.classifyTrimUrgency(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
    }

    @Test
    fun domainRoutingEnginePrunesStaleInternalHopPortsByTtl() {
        val t0 = 1_000_000L
        DomainRoutingEngine.registerInternalHop(localPort = 45001, nowMs = t0)
        DomainRoutingEngine.registerInternalHop(localPort = 45002, nowMs = t0 + 25_000L)

        // At t0 + 35s, port 45001 is stale (> 30s) while 45002 is still fresh (10s old)
        val removed = DomainRoutingEngine.pruneStaleInternalHops(nowMs = t0 + 35_000L)
        assertTrue("Expected stale internal hop port to be pruned", removed >= 1)
        assertFalse(DomainRoutingEngine.consumeInternalHop(45001))
        assertTrue(DomainRoutingEngine.consumeInternalHop(45002))
        assertFalse(DomainRoutingEngine.consumeInternalHop(45002))
    }

    @Test
    fun relayHostDiscoveryVerifiesSocks5OnlyHostWhenHttpDisabled() = runBlocking {
        // Spin up a minimal RFC 1928 SOCKS5 listener on loopback (no HTTP server running)
        val socksServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val socksPort = socksServer.localPort
        val acceptThread = Thread {
            runCatching {
                socksServer.soTimeout = 3_000
                socksServer.accept().use { client ->
                    val buf = ByteArray(3)
                    val read = client.getInputStream().read(buf)
                    if (read >= 3 && buf[0] == 0x05.toByte()) {
                        client.getOutputStream().write(byteArrayOf(0x05, 0x00))
                        client.getOutputStream().flush()
                    }
                }
            }
        }
        acceptThread.start()

        try {
            val beacon = DiscoveredRelayHost(
                hostIp = "127.0.0.1",
                httpPort = 65432, // Closed / disabled HTTP port
                socksPort = socksPort,
                dnsPort = 65433,
                vpnActive = true,
                dohProviderName = "Cloudflare",
                source = HostDiscoverySource.UDP_BEACON,
                httpRunning = false,
                socksRunning = true,
                dnsRunning = false,
                authRequired = false
            )
            val verified = RelayHostDiscovery.verifyDiscoveredBeacon(beacon, allowLoopback = true)
            assertNotNull("SOCKS5-only Host beacon should verify via RFC 1928 greeting", verified)
            assertEquals(socksPort, verified?.socksPort)
            assertFalse(verified?.httpRunning ?: true)
            assertTrue(verified?.socksRunning ?: false)
        } finally {
            runCatching { socksServer.close() }
            acceptThread.join(1_500)
        }
    }

    @Test
    fun fairQosSchedulerWindowRollPreservesRateUnderConcurrentThreads() {
        FairQosScheduler.resetForTest()
        FairQosScheduler.configure(
            enabled = true,
            profile = ThroughputProfile.MAX_THROUGHPUT,
            priorities = emptyMap()
        )
        try {
            var fakeNow = 10_000L
            FairQosScheduler.clockMillisProvider = { fakeNow }

            val clientIp = "192.168.49.25"
            // Record 1 MB inside the first 250ms window
            FairQosScheduler.onBytesTransferred(clientIp, 1_000_000)

            // Advance past the 250ms boundary and hit rollWindowIfNeeded simultaneously from 8 threads
            fakeNow += FairQosScheduler.WINDOW_MS + 10L
            val threads = 8
            val pool = Executors.newFixedThreadPool(threads)
            val ready = CountDownLatch(threads)
            val go = CountDownLatch(1)
            val done = CountDownLatch(threads)
            val observedRates = java.util.concurrent.CopyOnWriteArrayList<Long>()

            repeat(threads) {
                pool.submit {
                    ready.countDown()
                    go.await(2, TimeUnit.SECONDS)
                    observedRates.add(FairQosScheduler.currentWindowRateForTest(clientIp))
                    done.countDown()
                }
            }

            assertTrue(ready.await(2, TimeUnit.SECONDS))
            go.countDown()
            assertTrue(done.await(3, TimeUnit.SECONDS))
            pool.shutdownNow()

            // After CAS roll, prevWindowBytes = 1_000_000 so smoothed rate must stay 750_000 (never 0)
            val finalRate = FairQosScheduler.currentWindowRateForTest(clientIp)
            assertEquals(750_000L, finalRate)
            assertTrue("No concurrent reader should observe a wiped-out 0 rate", observedRates.all { it > 0L })
        } finally {
            FairQosScheduler.resetForTest()
        }
    }

    @Test
    fun httpProxyForceDohFailsClosedWithoutPlaintextFallback() = runBlocking {
        // Point DoH to a guaranteed-closed loopback URL so DoH resolution fails immediately
        val resolver = DohResolver(upstreamUrl = "https://127.0.0.1:1/dns-query")
        val cfg = GatewayConfig(
            httpEnabled = true,
            socksEnabled = false,
            dnsEnabled = false,
            proxyDnsViaDoh = true,
            requireVpnKillSwitch = false,
            adTrackerShieldEnabled = false
        )
        val server = HttpHttpsProxyServer(
            dohResolver = resolver,
            configProvider = { cfg },
            preferredLanIpProvider = { "127.0.0.1" },
            isVpnAllowed = { true }
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val port = ServerSocket(0).use { it.localPort }

        try {
            server.start(scope, "127.0.0.1", port)
            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 4_000
                // Request a domain that plaintext OS DNS could resolve ("localhost"),
                // which MUST fail closed with 502 when Force DoH fails.
                val req = "CONNECT localhost:443 HTTP/1.1\r\nHost: localhost:443\r\n\r\n"
                client.getOutputStream().write(req.toByteArray(Charsets.US_ASCII))
                client.getOutputStream().flush()

                val statusLine = BufferedReader(InputStreamReader(client.getInputStream())).readLine()
                assertNotNull("Expected HTTP error response line", statusLine)
                assertTrue(
                    "Expected 502 fail-closed response when Force DoH fails, got: $statusLine",
                    statusLine!!.contains("502")
                )
            }
        } finally {
            server.stop()
            resolver.close()
            scope.cancel()
        }
    }

    @Test
    fun zeroConfigAutoDetectEngineDisablesPacEndpointWhenZeroConfigIsOff() {
        ZeroConfigAutoDetectEngine.resetForTest()
        try {
            ZeroConfigAutoDetectEngine.updateDiscoveryHealth(
                wpadMdnsActive = false,
                udpBeaconActive = false,
                pacEndpointActive = true
            )
            val snapOff = ZeroConfigAutoDetectEngine.updateSnapshot(
                gatewayRunning = true,
                config = GatewayConfig(httpEnabled = true, zeroConfigEnabled = false),
                vpnStatus = VpnStatusInfo(),
                interfaces = emptyList(),
                wifiDirectState = WifiDirectHotspotState(),
                resolvedLanIp = "192.168.49.1",
                recordAuditTransitions = false
            )
            assertFalse(
                "pacEndpointActive must remain false when zeroConfigEnabled is false",
                snapOff.pacEndpointActive
            )

            val snapOn = ZeroConfigAutoDetectEngine.updateSnapshot(
                gatewayRunning = true,
                config = GatewayConfig(httpEnabled = true, zeroConfigEnabled = true),
                vpnStatus = VpnStatusInfo(),
                interfaces = emptyList(),
                wifiDirectState = WifiDirectHotspotState(),
                resolvedLanIp = "192.168.49.1",
                recordAuditTransitions = false
            )
            assertTrue(
                "pacEndpointActive should be true when zeroConfigEnabled, httpEnabled, and pacEndpointLive are all true",
                snapOn.pacEndpointActive
            )
        } finally {
            ZeroConfigAutoDetectEngine.resetForTest()
        }
    }

    @Test
    fun localNetworkScannerRejectsUnreachableConnectExceptionsAndAcceptsRefused() {
        assertTrue(LocalNetworkScanner.isConnectionRefusedMessage("Connection refused"))
        assertTrue(
            LocalNetworkScanner.isConnectionRefusedMessage(
                "failed to connect to /192.168.1.50 (port 80) from /192.168.1.2: connect failed: ECONNREFUSED (Connection refused)"
            )
        )
        assertFalse(LocalNetworkScanner.isConnectionRefusedMessage("Network is unreachable"))
        assertFalse(LocalNetworkScanner.isConnectionRefusedMessage("connect failed: ENETUNREACH (Network is unreachable)"))
        assertFalse(LocalNetworkScanner.isConnectionRefusedMessage("No route to host"))
        assertFalse(LocalNetworkScanner.isConnectionRefusedMessage(null))
    }

    @Test
    fun deferredSocks5SocketClosesLeakedDelegateWhenClosedDuringConnect() {
        val enteredConnector = CountDownLatch(1)
        val allowConnectorReturn = CountDownLatch(1)
        val innerSocketClosed = AtomicBoolean(false)
        val innerSocket = object : Socket() {
            override fun close() {
                innerSocketClosed.set(true)
                super.close()
            }
        }
        val deferred = SpeedTestEngine.DeferredSocks5Socket(
            config = GatewayConfig(),
            connector = { _, _, _, _ ->
                enteredConnector.countDown()
                allowConnectorReturn.await(3, TimeUnit.SECONDS)
                innerSocket
            }
        )

        val connectError = arrayOfNulls<Throwable>(1)
        val connectDone = CountDownLatch(1)
        val worker = Thread {
            try {
                deferred.connect(InetSocketAddress.createUnresolved("example.com", 443), 3_000)
            } catch (t: Throwable) {
                connectError[0] = t
            } finally {
                connectDone.countDown()
            }
        }
        worker.start()

        assertTrue("Connector should have started", enteredConnector.await(2, TimeUnit.SECONDS))
        deferred.close()
        allowConnectorReturn.countDown()
        assertTrue("Connect call should finish promptly", connectDone.await(3, TimeUnit.SECONDS))

        assertTrue(deferred.isClosed)
        assertFalse(deferred.isConnected)
        assertTrue("Late-returned delegate socket must be closed immediately", innerSocketClosed.get())
        assertTrue(
            "Expected IOException(\"Socket closed\") when closed mid-connect, got ${connectError[0]}",
            connectError[0] is IOException
        )
    }

    @Test
    fun dohResolverSingleflightRethrowsCancellationWithoutPoisoningWaiters() = runBlocking {
        val attemptCounter = AtomicInteger(0)
        val leaderBlockedInConnect = CountDownLatch(1)
        val leaderReleaseLatch = CountDownLatch(1)

        val testSocketFactory = object : SocketFactory() {
            override fun createSocket(): Socket {
                val attempt = attemptCounter.incrementAndGet()
                return if (attempt == 1) {
                    object : Socket() {
                        override fun connect(endpoint: SocketAddress?) = connect(endpoint, 5_000)
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {
                            leaderBlockedInConnect.countDown()
                            leaderReleaseLatch.await(5, TimeUnit.SECONDS)
                            throw IOException("Leader socket aborted")
                        }

                        override fun close() {
                            leaderReleaseLatch.countDown()
                            super.close()
                        }
                    }
                } else {
                    object : Socket() {
                        override fun connect(endpoint: SocketAddress?) = connect(endpoint, 5_000)
                        override fun connect(endpoint: SocketAddress?, timeout: Int) {
                            throw IOException("second-attempt-reached")
                        }
                    }
                }
            }

            override fun createSocket(host: String?, port: Int): Socket = throw UnsupportedOperationException()
            override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
                throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress?, port: Int): Socket = throw UnsupportedOperationException()
            override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
                throw UnsupportedOperationException()
        }

        val resolver = DohResolver(
            upstreamUrl = "https://dns.google/dns-query",
            socketFactory = testSocketFactory
        )
        val query = DnsPacketParser.buildQueryPacket("singleflight-cancel-test.example", DnsPacketParser.TYPE_A)
        val leaderCaughtCancellation = AtomicBoolean(false)
        val leaderSwallowedIntoResult = AtomicBoolean(false)

        try {
            val leaderJob = launch(Dispatchers.IO) {
                try {
                    resolver.resolveWireQuery(query, bypassCache = false)
                    leaderSwallowedIntoResult.set(true)
                } catch (_: CancellationException) {
                    leaderCaughtCancellation.set(true)
                }
            }

            assertTrue("Leader should enter Socket.connect", leaderBlockedInConnect.await(3, TimeUnit.SECONDS))

            val waiterDeferred = async(Dispatchers.IO) {
                resolver.resolveWireQuery(query, bypassCache = false)
            }

            // Give waiter a brief moment to attach to the in-flight CompletableDeferred
            Thread.sleep(60)
            leaderJob.cancel()
            leaderJob.join()

            val waiterResult = waiterDeferred.await()
            assertTrue(
                "Cancelled leader must propagate CancellationException instead of returning Result.failure",
                leaderCaughtCancellation.get() && !leaderSwallowedIntoResult.get()
            )
            assertTrue(
                "Waiter must retry cleanly and trigger a 2nd attempt instead of receiving leader's cancellation",
                attemptCounter.get() >= 2
            )
            assertTrue(
                "Waiter should receive the 2nd attempt outcome, got $waiterResult",
                waiterResult.isFailure && waiterResult.exceptionOrNull()?.message?.contains("second-attempt-reached") == true
            )
        } finally {
            leaderReleaseLatch.countDown()
            resolver.close()
        }
    }
}
