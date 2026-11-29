package com.example

import com.example.model.ClientPortSelection
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelReloadMode
import com.example.model.ClientVpnDataSettings
import com.example.model.DiscoveredRelayHost
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.network.DnsPacketParser
import com.example.network.DohDnsServer
import com.example.network.DohResolution
import com.example.network.DohResolver
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ServiceOptimizationPhase2UnitTest {

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    private fun readHttpHeaders(input: InputStream): Pair<String, Map<String, String>> {
        val raw = ByteArrayOutputStream()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        while (true) {
            val b = input.read()
            if (b < 0) break
            raw.write(b)
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                break
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        val lines = raw.toString(Charsets.US_ASCII.name()).split("\r\n").filter { it.isNotEmpty() }
        val startLine = lines.firstOrNull().orEmpty()
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        return startLine to headers
    }

    private fun readFixedBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = input.read(out, off, count - off)
            if (r < 0) throw IOException("Unexpected EOF reading $count bytes")
            off += r
        }
        return out
    }

    private fun readChunkedBody(input: InputStream): String {
        val body = ByteArrayOutputStream()
        while (true) {
            val lineBuf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) throw IOException("Unexpected EOF in chunk header")
                if (b == '\n'.code) break
                if (b != '\r'.code) lineBuf.write(b)
            }
            val sizeHex = lineBuf.toString(Charsets.US_ASCII.name()).substringBefore(';').trim()
            val chunkSize = sizeHex.toInt(16)
            if (chunkSize == 0) {
                // Consume trailing CRLF after 0-size chunk
                readFixedBytes(input, 2)
                break
            }
            body.write(readFixedBytes(input, chunkSize))
            readFixedBytes(input, 2) // CRLF after chunk payload
        }
        return body.toString(Charsets.UTF_8.name())
    }

    @Test
    fun httpKeepAlive_reusesClientAndUpstreamOriginSocketAndTracksTelemetry() = runBlocking {
        val originAcceptCount = AtomicInteger(0)
        val receivedPaths = CopyOnWriteArrayList<String>()
        var server: HttpHttpsProxyServer? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { originServer ->
            val originPort = originServer.localPort
            val originJob = launch(Dispatchers.IO) {
                while (true) {
                    val conn = runCatching { originServer.accept() }.getOrNull() ?: break
                    originAcceptCount.incrementAndGet()
                    launch(Dispatchers.IO) {
                        conn.use { s ->
                            val input = s.getInputStream()
                            val output = s.getOutputStream()
                            while (true) {
                                val (startLine, reqHeaders) = readHttpHeaders(input)
                                if (startLine.isEmpty()) break
                                receivedPaths.add(startLine)
                                when {
                                    startLine.startsWith("GET /one ") -> {
                                        val payload = "hello".toByteArray(Charsets.US_ASCII)
                                        val resp = ("HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: keep-alive\r\n\r\n")
                                            .toByteArray(Charsets.US_ASCII) + payload
                                        output.write(resp)
                                        output.flush()
                                    }
                                    startLine.startsWith("POST /two ") -> {
                                        val len = reqHeaders["content-length"]?.toInt() ?: 0
                                        val reqBody = String(readFixedBytes(input, len), Charsets.US_ASCII)
                                        assertEquals("ping", reqBody)
                                        val resp = (
                                            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: keep-alive\r\n\r\n" +
                                                "5\r\nworld\r\n0\r\n\r\n"
                                            ).toByteArray(Charsets.US_ASCII)
                                        output.write(resp)
                                        output.flush()
                                    }
                                    startLine.startsWith("HEAD /three ") -> {
                                        val resp = "HTTP/1.1 204 No Content\r\nConnection: keep-alive\r\n\r\n"
                                            .toByteArray(Charsets.US_ASCII)
                                        output.write(resp)
                                        output.flush()
                                    }
                                    else -> break
                                }
                            }
                        }
                    }
                }
            }

            val prevLoopbackIsolation = GatewayTelemetryStore.loopbackIsolationEnabled
            GatewayTelemetryStore.loopbackIsolationEnabled = true
            try {
                GatewayTelemetryStore.publishSecondTick()
                val reuseBefore = GatewayTelemetryStore.telemetry.value.httpKeepAliveReusedCount
                val config = GatewayConfig(
                    proxyDnsViaDoh = false,
                    loopbackIsolationEnabled = true,
                    domainRoutingRules = listOf(
                        DomainRoutingRule(pattern = "mock.origin.local", action = DomainRouteAction.BYPASS)
                    )
                )
                val doh = DohResolver(upstreamConfigProvider = { config })
                val proxyServer = HttpHttpsProxyServer(
                    dohResolver = doh,
                    configProvider = { config },
                    preferredLanIpProvider = { "127.0.0.1" },
                    isVpnAllowed = { true },
                    bypassDnsResolver = { listOf(InetAddress.getByName("127.0.0.1")) }
                )
                server = proxyServer
                val proxyPort = proxyServer.startOnLoopback(scope, findFreePort(), allowEphemeralFallback = true)

                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 5_000
                    val out = client.getOutputStream()
                    val inp = client.getInputStream()

                    // Request 1: GET /one with Content-Length
                    out.write(
                        ("GET http://mock.origin.local:$originPort/one HTTP/1.1\r\n" +
                            "Host: mock.origin.local:$originPort\r\n" +
                            "Connection: keep-alive\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    out.flush()
                    val (s1, h1) = readHttpHeaders(inp)
                    assertTrue("Expected HTTP 200 on req 1, got: $s1", s1.startsWith("HTTP/1.1 200"))
                    assertEquals("keep-alive", h1["connection"]?.lowercase())
                    val b1 = String(readFixedBytes(inp, h1["content-length"]!!.toInt()), Charsets.US_ASCII)
                    assertEquals("hello", b1)

                    // Request 2 on SAME client socket: POST /two with fixed request body + chunked response
                    out.write(
                        ("POST http://mock.origin.local:$originPort/two HTTP/1.1\r\n" +
                            "Host: mock.origin.local:$originPort\r\n" +
                            "Content-Length: 4\r\n" +
                            "Connection: keep-alive\r\n\r\nping").toByteArray(Charsets.US_ASCII)
                    )
                    out.flush()
                    val (s2, h2) = readHttpHeaders(inp)
                    assertTrue("Expected HTTP 200 on req 2, got: $s2", s2.startsWith("HTTP/1.1 200"))
                    assertEquals("chunked", h2["transfer-encoding"]?.lowercase())
                    val b2 = readChunkedBody(inp)
                    assertEquals("world", b2)

                    // Request 3 on SAME client socket: HEAD /three -> 204 No Content with Connection: close
                    out.write(
                        ("HEAD http://mock.origin.local:$originPort/three HTTP/1.1\r\n" +
                            "Host: mock.origin.local:$originPort\r\n" +
                            "Connection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)
                    )
                    out.flush()
                    val (s3, h3) = readHttpHeaders(inp)
                    assertTrue("Expected HTTP 204 on req 3, got: $s3", s3.startsWith("HTTP/1.1 204"))
                    assertEquals("close", h3["connection"]?.lowercase())
                }

                // Origin accepted ONLY ONE TCP connection across all 3 HTTP requests!
                assertEquals(1, originAcceptCount.get())
                assertEquals(3, receivedPaths.size)
                assertTrue(proxyServer.pooledOriginCount() >= 1)

                GatewayTelemetryStore.publishSecondTick()
                val reuseAfter = GatewayTelemetryStore.telemetry.value.httpKeepAliveReusedCount
                assertTrue("Expected >= 2 keep-alive reuses, got ${reuseAfter - reuseBefore}", reuseAfter - reuseBefore >= 2L)

                val trimmed = proxyServer.trimUpstreamPool(aggressive = true)
                assertTrue(trimmed >= 1)
                assertEquals(0, proxyServer.pooledOriginCount())
                doh.close()
            } finally {
                GatewayTelemetryStore.loopbackIsolationEnabled = prevLoopbackIsolation
                server?.stop()
                originJob.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun httpKeepAlive_retriesOnceOnStalePooledUpstreamSocket() = runBlocking {
        val originAcceptCount = AtomicInteger(0)
        var server: HttpHttpsProxyServer? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { originServer ->
            val originPort = originServer.localPort
            val originJob = launch(Dispatchers.IO) {
                while (true) {
                    val conn = runCatching { originServer.accept() }.getOrNull() ?: break
                    val idx = originAcceptCount.incrementAndGet()
                    launch(Dispatchers.IO) {
                        conn.use { s ->
                            val input = s.getInputStream()
                            val output = s.getOutputStream()
                            val (startLine, _) = readHttpHeaders(input)
                            if (startLine.isNotEmpty()) {
                                val body = if (idx == 1) "warm" else "fresh"
                                val resp = ("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: keep-alive\r\n\r\n$body")
                                    .toByteArray(Charsets.US_ASCII)
                                output.write(resp)
                                output.flush()
                                // On first connection, close immediately right after response so pooled socket goes stale
                            }
                        }
                    }
                }
            }

            val prevLoopbackIsolation = GatewayTelemetryStore.loopbackIsolationEnabled
            GatewayTelemetryStore.loopbackIsolationEnabled = true
            try {
                val config = GatewayConfig(
                    proxyDnsViaDoh = false,
                    loopbackIsolationEnabled = true,
                    domainRoutingRules = listOf(
                        DomainRoutingRule(pattern = "stale.origin.local", action = DomainRouteAction.BYPASS)
                    )
                )
                val doh = DohResolver(upstreamConfigProvider = { config })
                val proxyServer = HttpHttpsProxyServer(
                    dohResolver = doh,
                    configProvider = { config },
                    preferredLanIpProvider = { "127.0.0.1" },
                    isVpnAllowed = { true },
                    bypassDnsResolver = { listOf(InetAddress.getByName("127.0.0.1")) }
                )
                server = proxyServer
                val proxyPort = proxyServer.startOnLoopback(scope, findFreePort(), allowEphemeralFallback = true)

                // Call 1 warms pool (and server closes socket right after)
                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(
                        ("GET http://stale.origin.local:$originPort/warm HTTP/1.1\r\nHost: stale.origin.local:$originPort\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    client.getOutputStream().flush()
                    val (status, headers) = readHttpHeaders(client.getInputStream())
                    assertTrue("Expected HTTP 200 on warm req, got: $status", status.startsWith("HTTP/1.1 200"))
                    assertEquals("warm", String(readFixedBytes(client.getInputStream(), headers["content-length"]!!.toInt()), Charsets.US_ASCII))
                }

                // Give OS a moment to deliver FIN to proxy's pooled upstream socket
                Thread.sleep(50)

                // Call 2 borrows stale socket, detects EOF, retries seamlessly on fresh upstream connection
                Socket("127.0.0.1", proxyPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(
                        ("GET http://stale.origin.local:$originPort/fresh HTTP/1.1\r\nHost: stale.origin.local:$originPort\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    client.getOutputStream().flush()
                    val (status, headers) = readHttpHeaders(client.getInputStream())
                    assertTrue("Expected HTTP 200 on fresh retry req, got: $status", status.startsWith("HTTP/1.1 200"))
                    assertEquals("fresh", String(readFixedBytes(client.getInputStream(), headers["content-length"]!!.toInt()), Charsets.US_ASCII))
                }

                assertEquals(2, originAcceptCount.get())
                doh.close()
            } finally {
                GatewayTelemetryStore.loopbackIsolationEnabled = prevLoopbackIsolation
                server?.stop()
                originJob.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun dohAutoFailover_rotatesPastCooledDownProviderAndRestoresAfterCooldown() = runBlocking {
        var fakeClockMs = 1_000_000L
        var primaryHealthy = false
        val queriedUrls = CopyOnWriteArrayList<String>()

        val cfg = GatewayConfig(
            dohProvider = DohProvider.CLOUDFLARE,
            dohBackupFailoverEnabled = true,
            dohBackupProvider = DohProvider.ADGUARD
        )
        val resolver = DohResolver(
            upstreamUrl = cfg.effectiveDohUrl(),
            upstreamConfigProvider = { cfg }
        )
        resolver.clockMillisProvider = { fakeClockMs }
        resolver.resetHealthState()
        resolver.singleQueryExecutor = { queryPacket, url ->
            queriedUrls.add(url)
            if (url == DohProvider.CLOUDFLARE.url && !primaryHealthy) {
                Result.failure(IOException("Simulated Cloudflare TLS reset"))
            } else {
                val resp = DnsPacketParser.buildLocalARecordResponse(queryPacket, "93.184.216.34", ttlSeconds = 60)!!
                Result.success(
                    DohResolution(
                        responsePacket = resp,
                        fromCache = false,
                        latencyMs = 9L,
                        parsed = DnsPacketParser.parseResponse(resp),
                        resolvedUrl = url
                    )
                )
            }
        }

        try {
            val q1 = DnsPacketParser.buildQueryPacket("one.example.test", DnsPacketParser.TYPE_A)
            val r1 = resolver.resolveWireQuery(q1, bypassCache = true, allowFailover = true).getOrThrow()
            assertEquals(DohProvider.ADGUARD.displayName, r1.resolvedProviderName)
            assertFalse(resolver.isInCooldown(DohProvider.CLOUDFLARE.url, fakeClockMs))

            // Second primary failure trips FAILURES_BEFORE_COOLDOWN (2) and triggers 45s cooldown
            val q2 = DnsPacketParser.buildQueryPacket("two.example.test", DnsPacketParser.TYPE_A)
            val r2 = resolver.resolveWireQuery(q2, bypassCache = true, allowFailover = true).getOrThrow()
            assertEquals(DohProvider.ADGUARD.displayName, r2.resolvedProviderName)
            assertTrue(resolver.isInCooldown(DohProvider.CLOUDFLARE.url, fakeClockMs))

            GatewayTelemetryStore.publishSecondTick()
            assertEquals(DohProvider.ADGUARD.displayName, GatewayTelemetryStore.telemetry.value.activeFailoverDohName)
            assertTrue(GatewayTelemetryStore.telemetry.value.dohFailoverCount >= 2L)

            // Third query skips cooled-down primary altogether and goes straight to pinned ADGUARD
            queriedUrls.clear()
            val q3 = DnsPacketParser.buildQueryPacket("three.example.test", DnsPacketParser.TYPE_A)
            val r3 = resolver.resolveWireQuery(q3, bypassCache = true, allowFailover = true).getOrThrow()
            assertEquals(DohProvider.ADGUARD.displayName, r3.resolvedProviderName)
            assertEquals(listOf(DohProvider.ADGUARD.url), queriedUrls.toList())

            // Advance past cooldown and restore primary health -> recovers back to Cloudflare and clears failover state
            fakeClockMs += DohResolver.FAILURE_COOLDOWN_MS + 1_000L
            primaryHealthy = true
            queriedUrls.clear()
            val q4 = DnsPacketParser.buildQueryPacket("four.example.test", DnsPacketParser.TYPE_A)
            val r4 = resolver.resolveWireQuery(q4, bypassCache = true, allowFailover = true).getOrThrow()
            assertEquals(DohProvider.CLOUDFLARE.displayName, r4.resolvedProviderName)
            assertFalse(resolver.isInCooldown(DohProvider.CLOUDFLARE.url, fakeClockMs))

            GatewayTelemetryStore.publishSecondTick()
            assertNull(GatewayTelemetryStore.telemetry.value.activeFailoverDohName)
        } finally {
            resolver.close()
        }
    }

    @Test
    fun dohStrictMode_neverFallsBackToPlaintextWhenAllProvidersFail() = runBlocking {
        val cfg = GatewayConfig(proxyDnsViaDoh = true)
        val resolver = DohResolver(upstreamUrl = DohProvider.CLOUDFLARE.url, upstreamConfigProvider = { cfg })
        resolver.singleQueryExecutor = { _, url ->
            Result.failure(IOException("DoH endpoint unreachable: $url"))
        }

        try {
            try {
                resolver.resolveHostAddresses("blocked.failclosed.invalid", strictDoh = true)
                fail("Expected IOException in strict DoH mode when all DoH providers fail")
            } catch (expected: IOException) {
                assertTrue(
                    "Unexpected strict DoH message: ${expected.message}",
                    expected.message?.contains("blocked plaintext fallback", ignoreCase = true) == true
                )
            }
        } finally {
            resolver.close()
        }
    }

    @Test
    fun dohDnsServer_tcpClientReusesSingleConnectionAcrossMultipleQueries() = runBlocking {
        val cfg = GatewayConfig(dnsEnabled = true, loopbackIsolationEnabled = true)
        val resolver = DohResolver(upstreamUrl = DohProvider.CLOUDFLARE.url, upstreamConfigProvider = { cfg })
        resolver.singleQueryExecutor = { queryPacket, url ->
            val resp = DnsPacketParser.buildLocalARecordResponse(queryPacket, "93.184.216.34", ttlSeconds = 120)!!
            Result.success(
                DohResolution(
                    responsePacket = resp,
                    fromCache = false,
                    latencyMs = 4L,
                    parsed = DnsPacketParser.parseResponse(resp),
                    resolvedUrl = url
                )
            )
        }

        val dnsServer = DohDnsServer(
            dohResolver = resolver,
            configProvider = { cfg },
            isVpnAllowed = { true },
            preferredLanIpProvider = { "127.0.0.1" }
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val port = findFreePort()
        val prevLoopbackIsolation = GatewayTelemetryStore.loopbackIsolationEnabled
        GatewayTelemetryStore.loopbackIsolationEnabled = true

        try {
            dnsServer.start(scope, "127.0.0.1", port)
            Socket("127.0.0.1", port).use { tcpClient ->
                tcpClient.soTimeout = 5_000
                val out = tcpClient.getOutputStream()
                val inp = tcpClient.getInputStream()

                listOf("alpha.example.com", "beta.example.com").forEach { domain ->
                    val query = DnsPacketParser.buildQueryPacket(domain, DnsPacketParser.TYPE_A)
                    val qLen = query.size
                    val frame = ByteArray(2 + qLen)
                    frame[0] = ((qLen ushr 8) and 0xFF).toByte()
                    frame[1] = (qLen and 0xFF).toByte()
                    System.arraycopy(query, 0, frame, 2, qLen)
                    out.write(frame)
                    out.flush()

                    val lenBytes = readFixedBytes(inp, 2)
                    val respLen = ((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)
                    val respBytes = readFixedBytes(inp, respLen)
                    val parsedQ = DnsPacketParser.parseQuery(query)!!
                    val parsedR = DnsPacketParser.parseResponse(respBytes)!!
                    assertEquals(parsedQ.transactionId, parsedR.transactionId)
                    assertEquals(0, parsedR.rcode)
                    assertTrue(parsedR.answers.contains("93.184.216.34"))
                }
            }
        } finally {
            GatewayTelemetryStore.loopbackIsolationEnabled = prevLoopbackIsolation
            dnsServer.stop()
            resolver.close()
            scope.cancel()
        }
    }

    @Test
    fun clientVpnHotReloadAndOptInDefaults_workAsSpecified() {
        val defaultCfg = GatewayConfig()
        assertFalse(defaultCfg.dohBackupFailoverEnabled)
        assertEquals(DohProvider.QUAD9, defaultCfg.dohBackupProvider)
        assertEquals(0, defaultCfg.idleStandbyMinutes)

        val hostA = DiscoveredRelayHost(hostIp = "192.168.49.1", httpPort = 8118, socksPort = 1080, dnsPort = 5353)
        val hostB = hostA.copy(hostIp = "192.168.43.1")
        val portsAll = ClientPortSelection(useHttp = true, useSocks = true, useDns = true)
        val portsHttpOnly = ClientPortSelection(useHttp = true, useSocks = false, useDns = false)
        val baseSettings = ClientVpnDataSettings()

        // Unchanged
        assertEquals(
            ClientTunnelReloadMode.NONE,
            ClientVpnDataSettings.classifyReload(hostA, hostA, portsAll, portsAll, baseSettings, baseSettings)
        )

        // In-place only: autoReconnect, quicFastFailover, sessionDataLimitMb
        assertEquals(
            ClientTunnelReloadMode.IN_PLACE,
            ClientVpnDataSettings.classifyReload(
                hostA,
                hostA,
                portsAll,
                portsAll,
                baseSettings,
                baseSettings.copy(
                    autoReconnect = false,
                    quicFastFailover = false,
                    sessionDataLimitMb = 500
                )
            )
        )

        // Structural TUN rebind cases
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(hostA, hostA, portsAll, portsAll, baseSettings, baseSettings.copy(mtu = 1400))
        )
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(hostA, hostA, portsAll, portsAll, baseSettings, baseSettings.copy(bypassLan = false))
        )
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(hostA, hostA, portsAll, portsAll, baseSettings, baseSettings.copy(blockIpv6Leaks = false))
        )
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(
                hostA,
                hostA,
                portsAll,
                portsAll,
                baseSettings,
                baseSettings.copy(splitTunnelMode = ClientSplitTunnelMode.EXCLUDE, splitTunnelPackages = setOf("com.example.chat"))
            )
        )
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(hostA, hostA, portsAll, portsHttpOnly, baseSettings, baseSettings)
        )
        assertEquals(
            ClientTunnelReloadMode.TUN_REBIND,
            ClientVpnDataSettings.classifyReload(hostA, hostB, portsAll, portsAll, baseSettings, baseSettings)
        )
    }
}
