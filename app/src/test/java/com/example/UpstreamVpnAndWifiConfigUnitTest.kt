package com.example

import com.example.model.GatewayConfig
import com.example.network.UpstreamVpnProxyDialer
import com.example.network.WifiDirectHotspotManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class UpstreamVpnAndWifiConfigUnitTest {

    @Test
    fun upstreamDialer_autoChainsViaSocks5Primary_withRemoteDomainAtyp03() {
        val capturedHost = AtomicReference<String>()
        val capturedPort = AtomicReference<Int>()
        val serverReady = CountDownLatch(1)

        val mockSocksServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            serverReady.countDown()
            mockSocksServer.use { ss ->
                ss.accept().use { client ->
                    val input = client.getInputStream()
                    val output = client.getOutputStream()

                    // 1. Read greeting (VER=5, NMETHODS=1, NO_AUTH=0)
                    val greeting = ByteArray(3)
                    readFully(input, greeting)
                    assertEquals(0x05.toByte(), greeting[0])
                    output.write(byteArrayOf(0x05, 0x00))
                    output.flush()

                    // 2. Read CONNECT request
                    val header = ByteArray(4)
                    readFully(input, header)
                    assertEquals(0x05.toByte(), header[0])
                    assertEquals(0x01.toByte(), header[1]) // CONNECT
                    assertEquals(0x03.toByte(), header[3]) // DOMAINNAME (remote DNS inside VPN)

                    val hostLen = input.read()
                    val hostBytes = ByteArray(hostLen)
                    readFully(input, hostBytes)
                    capturedHost.set(String(hostBytes, Charsets.UTF_8))

                    val portBytes = ByteArray(2)
                    readFully(input, portBytes)
                    val port = ((portBytes[0].toInt() and 0xFF) shl 8) or (portBytes[1].toInt() and 0xFF)
                    capturedPort.set(port)

                    // 3. Reply success (VER=5, REP=0, RSV=0, ATYP=1, 0.0.0.0:0)
                    output.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                    output.flush()

                    // 4. Echo test payload over established tunnel
                    val payload = ByteArray(11)
                    readFully(input, payload)
                    output.write(payload)
                    output.flush()
                }
            }
        }
        serverThread.start()
        assertTrue(serverReady.await(2, TimeUnit.SECONDS))

        val cfg = GatewayConfig(
            upstreamVpnProxyEnabled = true,
            upstreamVpnHost = "127.0.0.1",
            upstreamVpnSocksPort = mockSocksServer.localPort,
            upstreamVpnHttpPort = null
        )

        val (socket, routeLabel) = UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
            targetHost = "example.org",
            targetPort = 443,
            config = cfg,
            connectTimeoutMs = 3_000
        )

        socket.use { s ->
            assertTrue("Expected VPN SOCKS5 route label, got $routeLabel", routeLabel.startsWith("VPN SOCKS5"))
            val msg = "hello-socks".toByteArray(Charsets.US_ASCII)
            s.getOutputStream().write(msg)
            s.getOutputStream().flush()
            val echoed = ByteArray(msg.size)
            readFully(s.getInputStream(), echoed)
            assertEquals("hello-socks", String(echoed, Charsets.US_ASCII))
        }

        serverThread.join(2_000)
        assertEquals("example.org", capturedHost.get())
        assertEquals(443, capturedPort.get())
    }

    @Test
    fun upstreamDialer_fallsBackToHttpConnect_whenSocks5PortUnreachable() {
        // Allocate and immediately close a port so SOCKS5 fails with connection refused
        val deadSocksPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        val capturedRequestLine = AtomicReference<String>()
        val serverReady = CountDownLatch(1)
        val mockHttpServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val serverThread = Thread {
            serverReady.countDown()
            mockHttpServer.use { ss ->
                ss.accept().use { client ->
                    val input = client.getInputStream()
                    val output = client.getOutputStream()
                    val headerText = readUntilDoubleCrlf(input)
                    capturedRequestLine.set(headerText.lineSequence().firstOrNull().orEmpty())

                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    output.flush()

                    val payload = ByteArray(10)
                    readFully(input, payload)
                    output.write(payload)
                    output.flush()
                }
            }
        }
        serverThread.start()
        assertTrue(serverReady.await(2, TimeUnit.SECONDS))

        val cfg = GatewayConfig(
            upstreamVpnProxyEnabled = true,
            upstreamVpnHost = "127.0.0.1",
            upstreamVpnSocksPort = deadSocksPort,
            upstreamVpnHttpPort = mockHttpServer.localPort
        )

        val (socket, routeLabel) = UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
            targetHost = "api.github.com",
            targetPort = 443,
            config = cfg,
            connectTimeoutMs = 3_000
        )

        socket.use { s ->
            assertTrue("Expected VPN HTTP fallback label, got $routeLabel", routeLabel.startsWith("VPN HTTP fallback"))
            val msg = "hello-http".toByteArray(Charsets.US_ASCII)
            s.getOutputStream().write(msg)
            s.getOutputStream().flush()
            val echoed = ByteArray(msg.size)
            readFully(s.getInputStream(), echoed)
            assertEquals("hello-http", String(echoed, Charsets.US_ASCII))
        }

        serverThread.join(2_000)
        assertEquals("CONNECT api.github.com:443 HTTP/1.1", capturedRequestLine.get())
    }

    @Test(expected = IOException::class)
    fun upstreamDialer_throwsDescriptiveException_whenBothPortsUnreachable() {
        val deadSocks = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val deadHttp = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        val cfg = GatewayConfig(
            upstreamVpnProxyEnabled = true,
            upstreamVpnHost = "127.0.0.1",
            upstreamVpnSocksPort = deadSocks,
            upstreamVpnHttpPort = deadHttp
        )

        UpstreamVpnProxyDialer.connectThroughUpstreamVpn(
            targetHost = "example.com",
            targetPort = 443,
            config = cfg,
            connectTimeoutMs = 1_500
        )
    }

    @Test
    fun upstreamDialer_detectsLoopbackPortCollisionsWithRelayGatePorts() {
        val cfg = GatewayConfig(
            httpPort = 8080,
            socksPort = 1080,
            dnsPort = 5353,
            dnsEnabled = true,
            zeroConfigEnabled = true
        )

        assertNotNull(UpstreamVpnProxyDialer.findPortCollision("127.0.0.1", 1080, null, cfg))
        assertNotNull(UpstreamVpnProxyDialer.findPortCollision("localhost", null, 8080, cfg))
        assertNotNull(UpstreamVpnProxyDialer.findPortCollision("127.0.0.1", 5353, null, cfg))

        // Formerly reserved transparent bridge ports (8180/8443) are now free to use
        assertNull(UpstreamVpnProxyDialer.findPortCollision("127.0.0.1", null, 8443, cfg))

        // Distinct custom V2Ray ports on loopback should have zero collisions
        assertNull(UpstreamVpnProxyDialer.findPortCollision("127.0.0.1", 10808, 10809, cfg))

        // Remote non-loopback host never collides with local RelayGate listening sockets
        assertNull(UpstreamVpnProxyDialer.findPortCollision("192.168.1.50", 1080, 8080, cfg))
    }

    @Test
    fun upstreamDialer_probeUpstreamPorts_reportsLiveReachabilityAndLatency() = runBlocking {
        val socksServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val httpServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))

        val t1 = Thread {
            runCatching {
                socksServer.use { ss ->
                    ss.accept().use { c ->
                        val g = ByteArray(3)
                        readFully(c.getInputStream(), g)
                        c.getOutputStream().write(byteArrayOf(0x05, 0x00))
                        c.getOutputStream().flush()
                    }
                }
            }
        }
        val t2 = Thread {
            runCatching {
                httpServer.use { ss ->
                    ss.accept().use { c ->
                        readUntilDoubleCrlf(c.getInputStream())
                        c.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                        c.getOutputStream().flush()
                    }
                }
            }
        }
        t1.start()
        t2.start()

        val probe = UpstreamVpnProxyDialer.probeUpstreamPorts(
            host = "127.0.0.1",
            socksPort = socksServer.localPort,
            httpPort = httpServer.localPort,
            timeoutMs = 2_000
        )

        t1.join(2_000)
        t2.join(2_000)

        assertTrue(probe.hasTested)
        assertFalse(probe.isTesting)
        assertEquals(true, probe.socksReachable)
        assertEquals(true, probe.httpReachable)
        assertNotNull(probe.socksLatencyMs)
        assertNotNull(probe.httpLatencyMs)
        assertTrue(probe.summary.contains("SOCKS5 :${socksServer.localPort} OK"))
        assertTrue(probe.summary.contains("HTTP :${httpServer.localPort} OK"))
    }

    @Test
    fun wifiDirectHelpers_sanitizeSsidAndValidateWpa2Passphrases() {
        assertEquals("RelayGate", WifiDirectHotspotManager.sanitizeSsidSuffix("   !!!   "))
        assertEquals("DIRECT-RG-MyVpn_01", WifiDirectHotspotManager.buildSafeSsid("My Vpn_01!!"))
        assertEquals("DIRECT-RG-12345678901234", WifiDirectHotspotManager.buildSafeSsid("12345678901234567890"))

        // Blank passphrase means auto-generate on start
        assertNull(WifiDirectHotspotManager.validatePassphrase(""))
        assertNull(WifiDirectHotspotManager.validatePassphrase("   "))

        // Valid 8..63 printable ASCII passphrases
        assertNull(WifiDirectHotspotManager.validatePassphrase("12345678"))
        assertNull(WifiDirectHotspotManager.validatePassphrase("MyStrong!Pass_2026"))
        assertNull(WifiDirectHotspotManager.validatePassphrase("A".repeat(63)))

        // Invalid lengths or non-ASCII characters
        assertNotNull(WifiDirectHotspotManager.validatePassphrase("short7"))
        assertNotNull(WifiDirectHotspotManager.validatePassphrase("A".repeat(64)))
        assertNotNull(WifiDirectHotspotManager.validatePassphrase("pass\nword123"))
        assertNotNull(WifiDirectHotspotManager.validatePassphrase("pässwörd123"))

        // Effective passphrase resolution
        assertEquals("MyCustomPass12", WifiDirectHotspotManager.resolveEffectivePassphrase(" MyCustomPass12 "))
        val autoGenerated = WifiDirectHotspotManager.resolveEffectivePassphrase("")
        assertEquals(12, autoGenerated.length)
        assertNotEquals("", autoGenerated)
    }

    @Test
    fun gatewayConfig_defaultAndCustomFlagsReflectStateAccurately() {
        val defaultCfg = GatewayConfig()
        assertFalse(defaultCfg.hasCustomGatewayPorts)
        assertFalse(defaultCfg.hasUpstreamVpnProxyConfigured)
        assertFalse(defaultCfg.hasCustomWifiDirectCredentials)

        val customCfg = defaultCfg.copy(
            httpPort = 8888,
            upstreamVpnProxyEnabled = true,
            upstreamVpnSocksPort = 10808,
            wifiDirectSsidSuffix = "HomeVPN",
            wifiDirectPassphrase = "MySecurePass99"
        )
        assertTrue(customCfg.hasCustomGatewayPorts)
        assertTrue(customCfg.hasUpstreamVpnProxyConfigured)
        assertTrue(customCfg.hasCustomWifiDirectCredentials)
    }

    private fun readFully(input: java.io.InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val n = input.read(target, offset, target.size - offset)
            if (n < 0) throw IOException("Unexpected EOF")
            offset += n
        }
    }

    private fun readUntilDoubleCrlf(input: java.io.InputStream): String {
        val sb = StringBuilder()
        while (!sb.endsWith("\r\n\r\n") && sb.length < 4096) {
            val b = input.read()
            if (b < 0) break
            sb.append(b.toChar())
        }
        return sb.toString()
    }
}
