package com.example

import com.example.data.audit.AuditLogRepository
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.ProtocolType
import com.example.model.TrafficStatus
import com.example.network.BoundedTtlCache
import com.example.network.DohResolver
import com.example.network.DomainRoutingEngine
import com.example.network.DomainValueTrie
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import com.example.network.SocketRelayEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

class Wave1OptimizationUnitTest {

    @Test
    fun domainValueTrie_matchesExactWildcardPortTrailingDotAndLongestSuffix() {
        val builder = DomainValueTrie.Builder<String>()
        builder.insert("*.example.com", "wild-example")
        builder.insert("api.example.com", "exact-api")
        builder.insert("sub.api.example.com", "sub-api")
        builder.insert("tracker.net", "bare-tracker")
        val trie = builder.build()

        assertEquals("exact-api", trie.match("API.EXAMPLE.COM:443."))
        assertEquals("wild-example", trie.match("cdn.example.com"))
        assertEquals("sub-api", trie.match("deep.sub.api.example.com."))
        assertEquals("bare-tracker", trie.match("tracker.net"))
        assertEquals("bare-tracker", trie.match("pixel.tracker.net:8443"))
        assertEquals("wild-example", trie.match("example.com"))
        assertNull(trie.match("notexample.com"))
    }

    @Test
    fun domainRoutingAndBlocklist_preservePrecedenceWithTrieIndex() {
        val rules = listOf(
            DomainRoutingRule(pattern = "*.corp.internal", action = DomainRouteAction.BYPASS, note = "corp"),
            DomainRoutingRule(pattern = "proxy.corp.internal", action = DomainRouteAction.SOCKS5, note = "proxy")
        )
        assertEquals("*.corp.internal", DomainRoutingEngine.matchRule("mail.corp.internal.", rules)?.pattern)
        assertEquals("proxy.corp.internal", DomainRoutingEngine.matchRule("PROXY.corp.internal:443", rules)?.pattern)
        assertNull(DomainRoutingEngine.matchRule("disabled.org", rules))

        val cfg = GatewayConfig(
            adTrackerShieldEnabled = true,
            customBlockedDomains = setOf("custom-ads.example")
        )
        assertTrue(SocketRelayEngine.isDomainBlocked("sub.custom-ads.example:443", cfg))
        assertTrue(SocketRelayEngine.isDomainBlocked("metrics.doubleclick.net", cfg))
        assertFalse(SocketRelayEngine.isDomainBlocked("developer.android.com", cfg))
    }

    @Test
    fun boundedTtlCache_evictsLruInOrderAndRespectsExpiry() {
        val cache = BoundedTtlCache<String, Long>(maxEntries = 3) { it }
        cache.put("k1", 10_000L)
        cache.put("k2", 10_000L)
        cache.put("k3", 10_000L)

        // Touch k1 so k2 becomes least-recently-used
        assertEquals(10_000L, cache.get("k1"))
        cache.put("k4", 5_000L)

        assertEquals(3, cache.size())
        assertNull(cache.get("k2"))
        assertNotNull(cache.get("k1"))
        assertNotNull(cache.get("k3"))
        assertNotNull(cache.get("k4"))

        // Expired trim removes k4 first at t=6000
        val trimmed = cache.trimTo(targetMax = 3, nowMillis = 6_000L)
        assertEquals(1, trimmed)
        assertNull(cache.get("k4"))
    }

    @Test
    fun httpProxy_bufferedChunkedStreamingTransfersExtensionsAndTrailersAccurately() = runBlocking {
        val origin = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val proxyPort = ServerSocket(0).use { it.localPort }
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
            isVpnAllowed = { true },
            preferredLanIpProvider = { "127.0.0.1" }
        )
        server.start(scope, "127.0.0.1", proxyPort)
        try {
            val receivedRequestBody = StringBuilder()
            val originJob = launch(Dispatchers.IO) {
                origin.accept().use { remote ->
                    val reader = remote.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val out = remote.getOutputStream()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    // Consume chunked upload
                    while (true) {
                        val sizeLine = reader.readLine() ?: break
                        val hex = sizeLine.substringBefore(';').trim()
                        val sz = hex.toInt(16)
                        if (sz == 0) {
                            while (true) {
                                val tr = reader.readLine() ?: break
                                if (tr.isEmpty()) break
                            }
                            break
                        }
                        val chars = CharArray(sz)
                        var read = 0
                        while (read < sz) {
                            val r = reader.read(chars, read, sz - read)
                            if (r <= 0) break
                            read += r
                        }
                        receivedRequestBody.append(chars, 0, read)
                        reader.readLine() // CRLF
                    }
                    val resp = "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                        "5\r\nHello\r\n6;ext=1\r\nWorld!\r\n0\r\nX-Trailer: ok\r\n\r\n"
                    out.write(resp.toByteArray(Charsets.US_ASCII))
                    out.flush()
                }
            }

            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 4_000
                val out = client.getOutputStream()
                val req = "POST http://127.0.0.1:${origin.localPort}/upload HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:${origin.localPort}\r\n" +
                    "Transfer-Encoding: chunked\r\n" +
                    "Connection: close\r\n\r\n" +
                    "5;note=a\r\nRelay\r\n4\r\nGate\r\n0\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                val rawResp = client.getInputStream().readBytes().toString(Charsets.US_ASCII)
                assertTrue(rawResp.contains("200 OK"))
                assertTrue(rawResp.contains("5\r\nHello\r\n"))
                assertTrue(rawResp.contains("6;ext=1\r\nWorld!\r\n"))
                assertTrue(rawResp.contains("X-Trailer: ok\r\n\r\n"))
            }
            originJob.join()
            assertEquals("RelayGate", receivedRequestBody.toString())
        } finally {
            server.stop()
            origin.close()
            scope.cancel()
        }
    }

    @Test
    fun telemetryStore_defersAuditProviderUntilAuditLoggingEnabled() {
        val invokes = AtomicInteger(0)
        GatewayTelemetryStore.auditLoggingEnabled = false
        GatewayTelemetryStore.attachAuditRepositoryProvider {
            invokes.incrementAndGet()
            throw IllegalStateException("Should not be resolved while audit logging is off")
        }

        GatewayTelemetryStore.addLog(
            clientIp = "192.168.49.5",
            protocol = ProtocolType.HTTPS,
            target = "example.com:443",
            detail = "Test connection",
            status = TrafficStatus.TUNNELED
        )
        GatewayTelemetryStore.recordPolicyAuditEvent("policy", "detail")
        GatewayTelemetryStore.flushPendingAuditVolume()

        assertEquals(0, invokes.get())
        GatewayTelemetryStore.attachAuditRepositoryProvider(null)
    }
}
