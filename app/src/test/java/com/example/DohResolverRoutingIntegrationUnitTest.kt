package com.example

import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.network.DnsPacketParser
import com.example.network.DohDnsServer
import com.example.network.DohResolution
import com.example.network.DohResolver
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import com.example.network.Socks5ProxyServer
import com.example.network.SpeedTestEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.UnknownHostException

class DohResolverRoutingIntegrationUnitTest {

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    private fun buildCnameOnlyResponse(queryPacket: ByteArray, cnameTarget: String): ByteArray {
        val parsedQ = DnsPacketParser.parseQuery(queryPacket)!!
        val out = ByteArrayOutputStream()
        // Header: copy TX ID, set QR=1, RA=1, QDCOUNT=1, ANCOUNT=1
        out.write((parsedQ.transactionId ushr 8) and 0xFF)
        out.write(parsedQ.transactionId and 0xFF)
        out.write(0x81)
        out.write(0x80)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00)
        out.write(0x00); out.write(0x00)

        // Question section
        for (label in parsedQ.domain.split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.write(bytes.size)
            out.write(bytes)
        }
        out.write(0x00)
        out.write((parsedQ.qType ushr 8) and 0xFF)
        out.write(parsedQ.qType and 0xFF)
        out.write(0x00); out.write(0x01)

        // CNAME RDATA encoded as DNS wire name
        val rdata = ByteArrayOutputStream()
        for (label in cnameTarget.trimEnd('.').split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            rdata.write(bytes.size)
            rdata.write(bytes)
        }
        rdata.write(0x00)
        val rdataBytes = rdata.toByteArray()

        // Answer RR: pointer 0xC00C, TYPE_CNAME (5), CLASS IN (1), TTL 60, RDLENGTH, RDATA
        out.write(0xC0); out.write(0x0C)
        out.write(0x00); out.write(DnsPacketParser.TYPE_CNAME)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00); out.write(0x00); out.write(60)
        out.write((rdataBytes.size ushr 8) and 0xFF)
        out.write(rdataBytes.size and 0xFF)
        out.write(rdataBytes)
        return out.toByteArray()
    }

    @Test
    fun dohResolver_validatesRfc8484WireResponsesAndRejectsHtmlOrQueryEcho() {
        val resolver = DohResolver()
        try {
            val query = DnsPacketParser.buildQueryPacket("example.com", DnsPacketParser.TYPE_A)
            val validResp = DnsPacketParser.buildLocalARecordResponse(query, "93.184.216.34", 60)!!

            // Accepts exact and parameterized RFC 8484 media types
            val parsed = resolver.validateAndParseWireResponse(validResp, "application/dns-message; charset=binary")
            assertEquals(0, parsed.rcode)
            assertEquals(listOf("93.184.216.34"), parsed.answers)

            // Rejects non-DoH Content-Type (e.g. captive portal HTML page)
            try {
                resolver.validateAndParseWireResponse("<html>portal</html>".toByteArray(), "text/html")
                fail("Expected IOException for text/html Content-Type")
            } catch (expected: IOException) {
                assertTrue(expected.message?.contains("Content-Type") == true)
            }

            // Rejects packet without DNS QR=1 response bit (e.g. echoed DNS query)
            try {
                resolver.validateAndParseWireResponse(query, "application/dns-message")
                fail("Expected IOException for packet missing QR=1 bit")
            } catch (expected: IOException) {
                assertTrue(expected.message?.contains("QR") == true)
            }

            // Rejects truncated wire responses (<12 bytes)
            try {
                resolver.validateAndParseWireResponse(byteArrayOf(1, 2, 3), "application/dns-message")
                fail("Expected IOException for undersized response")
            } catch (expected: IOException) {
                assertTrue(expected.message?.contains("size") == true)
            }
        } finally {
            resolver.close()
        }
    }

    @Test
    fun dohResolver_followsCnameChainAndProvidesStrictOkHttpDnsAdapter() = runBlocking {
        val cfg = GatewayConfig(proxyDnsViaDoh = true)
        val resolver = DohResolver(upstreamUrl = DohProvider.CLOUDFLARE.url, upstreamConfigProvider = { cfg })
        resolver.singleQueryExecutor = { queryPacket, url ->
            val q = DnsPacketParser.parseQuery(queryPacket)!!
            val respPacket = when (q.domain.lowercase()) {
                "alias.service.test" -> buildCnameOnlyResponse(queryPacket, "edge.service.test")
                "edge.service.test" -> if (q.qType == DnsPacketParser.TYPE_A) {
                    DnsPacketParser.buildLocalARecordResponse(queryPacket, "203.0.113.42", 120)!!
                } else {
                    DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 0)
                }
                else -> DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 3)
            }
            Result.success(
                DohResolution(
                    responsePacket = respPacket,
                    fromCache = false,
                    latencyMs = 5L,
                    parsed = DnsPacketParser.parseResponse(respPacket),
                    resolvedUrl = url
                )
            )
        }

        try {
            // 1. CNAME chain resolves seamlessly to target A record
            val addrs = resolver.resolveHostAddresses("alias.service.test", strictDoh = true)
            assertEquals(listOf("203.0.113.42"), addrs.map { it.hostAddress })

            // 2. OkHttp Dns adapter uses DoH and honors bypass rules without leaking unknown hosts
            val okDns = resolver.asOkHttpDns(
                strictDoh = true,
                bypassMatcher = { it == "bypass.local" },
                bypassResolver = { listOf(InetAddress.getByName("127.0.0.1")) }
            )
            assertEquals(listOf("203.0.113.42"), okDns.lookup("alias.service.test").map { it.hostAddress })
            assertEquals(listOf("127.0.0.1"), okDns.lookup("bypass.local").map { it.hostAddress })

            try {
                okDns.lookup("missing.failclosed.test")
                fail("Expected UnknownHostException when strict DoH finds no records")
            } catch (_: UnknownHostException) {
                // Expected fail-closed behavior for OkHttp Dns contract
            }
        } finally {
            resolver.close()
        }
    }

    @Test
    fun localHttpSocks5AndDnsRouting_allResolveThroughDohResolver() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val prevLoopback = GatewayTelemetryStore.loopbackIsolationEnabled
        GatewayTelemetryStore.loopbackIsolationEnabled = true

        val config = GatewayConfig(
            proxyDnsViaDoh = true,
            dnsEnabled = true,
            loopbackIsolationEnabled = true
        )
        val resolver = DohResolver(upstreamUrl = DohProvider.CLOUDFLARE.url, upstreamConfigProvider = { config })
        resolver.singleQueryExecutor = { queryPacket, url ->
            val q = DnsPacketParser.parseQuery(queryPacket)!!
            val resp = if (q.domain.equals("service.doh.test", ignoreCase = true) && q.qType == DnsPacketParser.TYPE_A) {
                DnsPacketParser.buildLocalARecordResponse(queryPacket, "127.0.0.1", 60)!!
            } else {
                DnsPacketParser.buildErrorResponse(queryPacket, queryPacket.size, rcode = 3)
            }
            Result.success(
                DohResolution(
                    responsePacket = resp,
                    fromCache = false,
                    latencyMs = 3L,
                    parsed = DnsPacketParser.parseResponse(resp),
                    resolvedUrl = url
                )
            )
        }

        val httpPort = findFreePort()
        val socksPort = findFreePort()
        val dnsPort = findFreePort()

        val httpServer = HttpHttpsProxyServer(
            dohResolver = resolver,
            configProvider = { config.copy(httpPort = httpPort, socksPort = socksPort, dnsPort = dnsPort) },
            preferredLanIpProvider = { "127.0.0.1" },
            isVpnAllowed = { true }
        )
        val socksServer = Socks5ProxyServer(
            dohResolver = resolver,
            configProvider = { config.copy(httpPort = httpPort, socksPort = socksPort, dnsPort = dnsPort) },
            isVpnAllowed = { true },
            preferredLanIpProvider = { "127.0.0.1" }
        )
        val dnsServer = DohDnsServer(
            dohResolver = resolver,
            configProvider = { config.copy(httpPort = httpPort, socksPort = socksPort, dnsPort = dnsPort) },
            isVpnAllowed = { true },
            preferredLanIpProvider = { "127.0.0.1" }
        )

        ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { mockOrigin ->
            val originPort = mockOrigin.localPort
            val originJob = launch(Dispatchers.IO) {
                while (true) {
                    val conn = runCatching { mockOrigin.accept() }.getOrNull() ?: break
                    launch(Dispatchers.IO) {
                        conn.use { s ->
                            val buf = ByteArray(1024)
                            val n = s.getInputStream().read(buf)
                            if (n > 0) {
                                val text = String(buf, 0, n, Charsets.US_ASCII)
                                val out = s.getOutputStream()
                                if (text.startsWith("GET ")) {
                                    val body = "DOH-HTTP-OK"
                                    out.write(
                                        ("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body")
                                            .toByteArray(Charsets.US_ASCII)
                                    )
                                } else {
                                    out.write("DOH-SOCKS-OK\n".toByteArray(Charsets.US_ASCII))
                                }
                                out.flush()
                            }
                        }
                    }
                }
            }

            try {
                httpServer.start(scope, "127.0.0.1", httpPort)
                socksServer.start(scope, "127.0.0.1", socksPort)
                dnsServer.start(scope, "127.0.0.1", dnsPort)

                // 1. HTTP proxy resolves service.doh.test via DohResolver -> 127.0.0.1 and fetches mock origin
                Socket("127.0.0.1", httpPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(
                        ("GET http://service.doh.test:$originPort/ping HTTP/1.1\r\n" +
                            "Host: service.doh.test:$originPort\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charsets.US_ASCII)
                    )
                    client.getOutputStream().flush()
                    val responseText = client.getInputStream().bufferedReader().readText()
                    assertTrue("Expected 200 OK via DoH HTTP route, got: $responseText", responseText.contains("DOH-HTTP-OK"))
                }

                // 2. HTTP proxy strict DoH blocks unresolvable host (no plaintext OS DNS fallback)
                Socket("127.0.0.1", httpPort).use { client ->
                    client.soTimeout = 5_000
                    client.getOutputStream().write(
                        "CONNECT unresolvable.invalid:443 HTTP/1.1\r\nHost: unresolvable.invalid:443\r\n\r\n"
                            .toByteArray(Charsets.US_ASCII)
                    )
                    client.getOutputStream().flush()
                    val statusLine = client.getInputStream().bufferedReader().readLine().orEmpty()
                    assertTrue("Expected 502 on strict DoH failure, got: $statusLine", statusLine.contains("502"))
                }

                // 3. SOCKS5 ATYP=0x03 resolves service.doh.test via DohResolver -> 127.0.0.1 and tunnels payload
                Socket("127.0.0.1", socksPort).use { client ->
                    client.soTimeout = 5_000
                    val out = client.getOutputStream()
                    val inp = DataInputStream(client.getInputStream())
                    out.write(byteArrayOf(0x05, 0x01, 0x00))
                    out.flush()
                    assertEquals(0x05, inp.readUnsignedByte())
                    assertEquals(0x00, inp.readUnsignedByte())

                    val hostBytes = "service.doh.test".toByteArray(Charsets.US_ASCII)
                    val req = ByteArray(7 + hostBytes.size)
                    req[0] = 0x05; req[1] = 0x01; req[2] = 0x00; req[3] = 0x03
                    req[4] = hostBytes.size.toByte()
                    System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
                    req[5 + hostBytes.size] = ((originPort ushr 8) and 0xFF).toByte()
                    req[6 + hostBytes.size] = (originPort and 0xFF).toByte()
                    out.write(req)
                    out.flush()

                    val reply = ByteArray(10)
                    inp.readFully(reply)
                    assertEquals(0x00.toByte(), reply[1])

                    out.write("PING\n".toByteArray(Charsets.US_ASCII))
                    out.flush()
                    val line = inp.bufferedReader().readLine()
                    assertEquals("DOH-SOCKS-OK", line)
                }

                // 4. Local UDP DNS server forwards query through DohResolver and replies with A record
                DatagramSocket().use { udp ->
                    udp.soTimeout = 4_000
                    val q = DnsPacketParser.buildQueryPacket("service.doh.test", DnsPacketParser.TYPE_A)
                    udp.send(DatagramPacket(q, q.size, InetAddress.getByName("127.0.0.1"), dnsPort))
                    val buf = ByteArray(512)
                    val replyPkt = DatagramPacket(buf, buf.size)
                    udp.receive(replyPkt)
                    val parsed = DnsPacketParser.parseResponse(replyPkt.data, replyPkt.length)!!
                    assertEquals(0, parsed.rcode)
                    assertEquals(listOf("127.0.0.1"), parsed.answers)
                }
            } finally {
                GatewayTelemetryStore.loopbackIsolationEnabled = prevLoopback
                httpServer.stop()
                socksServer.stop()
                dnsServer.stop()
                resolver.close()
                originJob.cancel()
                scope.cancel()
            }
        }
    }

    @Test
    fun speedTestSocks5DeferredDns_preservesHostnameWithoutLocalOsLookup() {
        val deferredDns = SpeedTestEngine.createSocks5DeferredDns()
        val addrs = deferredDns.lookup("speed.cloudflare.com")
        assertEquals(1, addrs.size)
        val socketAddr = InetSocketAddress(addrs.first(), 443)
        assertEquals("speed.cloudflare.com", socketAddr.hostString)
    }
}
