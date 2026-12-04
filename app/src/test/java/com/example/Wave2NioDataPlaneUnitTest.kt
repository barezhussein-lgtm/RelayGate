package com.example

import com.example.model.GatewayConfig
import com.example.model.ThroughputProfile
import com.example.network.DirectBufferPool
import com.example.network.DirectBufferSizeClass
import com.example.network.DohResolver
import com.example.network.GatewayTelemetryStore
import com.example.network.HttpHttpsProxyServer
import com.example.network.NioSocketReactor
import com.example.network.RelayBufferPool
import com.example.network.SocketRelayEngine
import com.example.network.Socks5ProxyServer
import com.example.network.TunPacketRelay
import com.example.network.UpstreamPoolKey
import com.example.network.UpstreamSocketPoolManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

class Wave2NioDataPlaneUnitTest {

    @Test
    fun directBufferPool_doubleCloseGuardAndTrimRespectCapacity() {
        DirectBufferPool.trimTo(0)
        val inUseBefore = DirectBufferPool.stats().totalInUse
        val lease1 = DirectBufferPool.borrowBulk()
        assertEquals(DirectBufferSizeClass.BULK_64KB, lease1.sizeClass)
        assertTrue(lease1.buffer.isDirect)
        lease1.buffer.putInt(0x12345678)
        lease1.close()
        // Double close is safe and must not push duplicate instance into pool
        lease1.close()

        val statsAfterReturn = DirectBufferPool.stats()
        assertTrue(statsAfterReturn.totalAvailable >= 1)
        assertEquals(inUseBefore, statsAfterReturn.totalInUse)

        val reused = DirectBufferPool.borrowBulk()
        assertEquals(0, reused.buffer.position())
        assertEquals(reused.capacity, reused.buffer.limit())
        reused.close()

        assertTrue(DirectBufferPool.trimTo(0) >= 1)
        assertEquals(0L, DirectBufferPool.stats().idleBytes)
    }

    @Test
    fun nioSocketReactor_bidirectionalBulkSpliceAndHalfClosePreserveBytes() = runBlocking {
        val reactor = NioSocketReactor(workerCount = 2)
        val server = ServerSocketChannel.open().apply {
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        }
        val port = (server.localAddress as InetSocketAddress).port
        SocketRelayEngine.configureProfile(ThroughputProfile.MAX_THROUGHPUT)

        val clientPayload = ByteArray(256 * 1024) { (it * 31 + 7).toByte() }
        val expectedDigest = MessageDigest.getInstance("SHA-256").digest(clientPayload)

        val upstreamEchoJob = launch(Dispatchers.IO) {
            server.accept().use { remote ->
                val received = remote.socket().getInputStream().readBytes()
                val out = remote.socket().getOutputStream()
                out.write(received)
                out.flush()
            }
        }

        val proxyServer = ServerSocketChannel.open().apply {
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        }
        val proxyPort = (proxyServer.localAddress as InetSocketAddress).port

        val spliceJob = launch(Dispatchers.IO) {
            val clientCh = proxyServer.accept()
            val remoteCh = SocketChannel.open(InetSocketAddress("127.0.0.1", port))
            reactor.spliceSuspended(
                clientChannel = clientCh,
                remoteChannel = remoteCh,
                clientIp = "127.0.0.1",
                recordTelemetry = false
            )
        }

        try {
            val clientSocket = Socket("127.0.0.1", proxyPort)
            clientSocket.soTimeout = 5_000
            val writerJob = launch(Dispatchers.IO) {
                clientSocket.getOutputStream().write(clientPayload)
                clientSocket.getOutputStream().flush()
                clientSocket.shutdownOutput()
            }
            val replyBytes = clientSocket.getInputStream().readBytes()
            writerJob.join()
            clientSocket.close()

            withTimeout(5_000L) {
                spliceJob.join()
                upstreamEchoJob.join()
            }

            assertEquals(clientPayload.size, replyBytes.size)
            assertArrayEquals(expectedDigest, MessageDigest.getInstance("SHA-256").digest(replyBytes))
            assertEquals(0, reactor.activeSessionCount())
            assertEquals(0, DirectBufferPool.stats().totalInUse)
        } finally {
            reactor.shutdown()
            runCatching { server.close() }
            runCatching { proxyServer.close() }
        }
    }

    @Test
    fun upstreamSocketPoolManager_evictsIdleKeepAliveSocketImmediatelyOnRemoteFin() {
        val pool = UpstreamSocketPoolManager(
            maxTotalConnections = 8,
            maxPerOrigin = 2,
            idleTtlMs = 30_000L
        )
        val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val clientCh = SocketChannel.open(InetSocketAddress("127.0.0.1", server.localPort))
        val accepted = server.accept()
        val key = UpstreamPoolKey("keepalive.test", server.localPort, "direct")
        try {
            assertTrue(pool.release(key, clientCh.socket(), "127.0.0.1", bypassedNonVpn = false))
            assertEquals(1, pool.totalCount())

            // Close server side WITHOUT running any periodic reaper: NioSocketReactor OP_READ must evict it
            accepted.close()
            val deadline = System.currentTimeMillis() + 1_500L
            while (pool.totalCount() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }
            assertEquals(0, pool.totalCount())
            assertTrue(pool.stats().evictedStale >= 1L)
        } finally {
            pool.clear()
            runCatching { accepted.close() }
            runCatching { clientCh.close() }
            runCatching { server.close() }
        }
    }

    @Test
    fun httpConnectProxy_streamsThroughNioSelectorReactor() = runBlocking {
        val origin = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val proxyPort = ServerSocket(0).use { it.localPort }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val httpProxy = HttpHttpsProxyServer(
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
        httpProxy.start(scope, "127.0.0.1", proxyPort)

        val originJob = launch(Dispatchers.IO) {
            origin.accept().use { remote ->
                val buf = ByteArray(10)
                val n = remote.getInputStream().read(buf)
                if (n > 0) {
                    remote.getOutputStream().write(buf, 0, n)
                    remote.getOutputStream().flush()
                }
            }
        }

        try {
            Socket("127.0.0.1", proxyPort).use { client ->
                client.soTimeout = 4_000
                val out = client.getOutputStream()
                val inp = client.getInputStream()
                val req = "CONNECT 127.0.0.1:${origin.localPort} HTTP/1.1\r\nHost: 127.0.0.1:${origin.localPort}\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()

                val statusBuilder = StringBuilder()
                while (!statusBuilder.endsWith("\r\n\r\n")) {
                    val ch = inp.read()
                    if (ch < 0) break
                    statusBuilder.append(ch.toChar())
                }
                assertTrue(statusBuilder.toString().startsWith("HTTP/1.1 200"))

                out.write("HELLO-NIO!".toByteArray(Charsets.US_ASCII))
                out.flush()
                val reply = ByteArray(10)
                var read = 0
                while (read < reply.size) {
                    val n = inp.read(reply, read, reply.size - read)
                    if (n <= 0) break
                    read += n
                }
                assertEquals("HELLO-NIO!", String(reply, 0, read, Charsets.US_ASCII))
            }
            withTimeout(4_000L) { originJob.join() }
        } finally {
            httpProxy.stop()
            runCatching { origin.close() }
            scope.cancel()
            GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false)
        }
    }

    @Test
    fun tunPacketRelay_nioMultiplexerAndSerializedEgressRelayTcpStreamEndToEnd() = runBlocking {
        val origin = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val socksPort = ServerSocket(0).use { it.localPort }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val socksServer = Socks5ProxyServer(
            dohResolver = DohResolver(),
            configProvider = {
                GatewayConfig(
                    socksPort = socksPort,
                    proxyDnsViaDoh = false,
                    loopbackIsolationEnabled = false
                )
            },
            isVpnAllowed = { true },
            preferredLanIpProvider = { "127.0.0.1" }
        )
        socksServer.start(scope, "127.0.0.1", socksPort)

        val originJob = launch(Dispatchers.IO) {
            origin.accept().use { remote ->
                val buf = ByteArray(4)
                val n = remote.getInputStream().read(buf)
                if (n == 4) {
                    remote.getOutputStream().write("PONG".toByteArray(Charsets.US_ASCII))
                    remote.getOutputStream().flush()
                }
            }
        }

        val clientWriteToTun = PipedOutputStream()
        val rawTunPipeIn = PipedInputStream(clientWriteToTun, 32 * 1024)
        val tunReadsFromClient = object : java.io.InputStream() {
            override fun read(): Int = rawTunPipeIn.read()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len < 20) return rawTunPipeIn.read(b, off, len)
                var got = 0
                while (got < 20) {
                    val n = rawTunPipeIn.read(b, off + got, 20 - got)
                    if (n < 0) return if (got == 0) -1 else got
                    got += n
                }
                val ipTotal = (((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF))
                    .coerceAtMost(len)
                while (got < ipTotal) {
                    val n = rawTunPipeIn.read(b, off + got, ipTotal - got)
                    if (n < 0) break
                    got += n
                }
                return got
            }
            override fun close() = rawTunPipeIn.close()
        }
        val clientReadsFromTun = PipedInputStream(32 * 1024)
        val tunWritesToClient = PipedOutputStream(clientReadsFromTun)

        val streamsOpened = AtomicInteger(0)
        val relay = TunPacketRelay(
            hostIp = "127.0.0.1",
            hostSocksPort = socksPort,
            hostDnsPort = 5353,
            protectDatagram = { true },
            protectSocket = { true },
            onBytesTransferred = { _, _ -> },
            onDnsForwarded = {},
            onTcpStreamOpened = { streamsOpened.incrementAndGet() }
        )
        val relayJob = launch(Dispatchers.IO) {
            relay.runLoopStreams(scope, tunReadsFromClient, tunWritesToClient)
        }

        val clientIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val remoteIp = byteArrayOf(127, 0, 0, 1)
        val clientPort = 55123
        val remotePort = origin.localPort
        val initialClientSeq = 1000L

        try {
            // 1. Send TCP SYN into TUN
            val synPkt = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = clientIp,
                dstIp = remoteIp,
                srcPort = clientPort,
                dstPort = remotePort,
                seqNum = initialClientSeq,
                ackNum = 0L,
                flags = TunPacketRelay.TCP_SYN,
                windowSize = 65535
            )
            clientWriteToTun.write(synPkt)
            clientWriteToTun.flush()

            // Helper to read next complete IPv4 packet from TUN egress stream
            fun readNextTunPacket(): ByteArray {
                val hdr = ByteArray(20)
                var got = 0
                while (got < 20) {
                    val n = clientReadsFromTun.read(hdr, got, 20 - got)
                    if (n < 0) throw IllegalStateException("TUN stream closed")
                    got += n
                }
                val totalLen = ((hdr[2].toInt() and 0xFF) shl 8) or (hdr[3].toInt() and 0xFF)
                val full = ByteArray(totalLen)
                System.arraycopy(hdr, 0, full, 0, 20)
                var rem = 20
                while (rem < totalLen) {
                    val n = clientReadsFromTun.read(full, rem, totalLen - rem)
                    if (n < 0) throw IllegalStateException("TUN truncated packet")
                    rem += n
                }
                return full
            }

            // 2. Expect SYN+ACK via Serialized TunEgressWriter
            val synAckRaw = withTimeout(4_000L) { readNextTunPacket() }
            val synAckTcp = TunPacketRelay.parseIpv4TcpPacket(synAckRaw, synAckRaw.size)!!
            assertTrue((synAckTcp.flags and (TunPacketRelay.TCP_SYN or TunPacketRelay.TCP_ACK)) == (TunPacketRelay.TCP_SYN or TunPacketRelay.TCP_ACK))
            assertEquals(1, streamsOpened.get())
            assertEquals(1, relay.activeSessionCount())

            // 3. Complete handshake + send "PING"
            val serverNextSeq = (synAckTcp.seqNum + 1L) and 0xFFFFFFFFL
            val dataPkt = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = clientIp,
                dstIp = remoteIp,
                srcPort = clientPort,
                dstPort = remotePort,
                seqNum = initialClientSeq + 1L,
                ackNum = serverNextSeq,
                flags = TunPacketRelay.TCP_ACK or TunPacketRelay.TCP_PSH,
                payload = "PING".toByteArray(Charsets.US_ASCII),
                windowSize = 65535
            )
            clientWriteToTun.write(dataPkt)
            clientWriteToTun.flush()

            // 4. Read packets until we observe "PONG" payload from origin over TunNioTcpMultiplexer
            var receivedPong = ""
            var lastServerSeqEnd = serverNextSeq
            withTimeout(4_000L) {
                while (!receivedPong.contains("PONG")) {
                    val pktRaw = readNextTunPacket()
                    val tcp = TunPacketRelay.parseIpv4TcpPacket(pktRaw, pktRaw.size) ?: continue
                    if (tcp.payload.isNotEmpty()) {
                        receivedPong += String(tcp.payload, Charsets.US_ASCII)
                        lastServerSeqEnd = (tcp.seqNum + tcp.payload.size.toLong()) and 0xFFFFFFFFL
                    }
                }
            }
            assertEquals("PONG", receivedPong)

            // 5. ACK server's data and send RST -> verify unacked slab release & session cleanup
            val ackPkt = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = clientIp,
                dstIp = remoteIp,
                srcPort = clientPort,
                dstPort = remotePort,
                seqNum = initialClientSeq + 5L,
                ackNum = lastServerSeqEnd,
                flags = TunPacketRelay.TCP_ACK,
                windowSize = 65535
            )
            clientWriteToTun.write(ackPkt)
            clientWriteToTun.flush()

            val rstPkt = TunPacketRelay.buildIpv4TcpPacket(
                srcIp = clientIp,
                dstIp = remoteIp,
                srcPort = clientPort,
                dstPort = remotePort,
                seqNum = initialClientSeq + 5L,
                ackNum = lastServerSeqEnd,
                flags = TunPacketRelay.TCP_RST
            )
            clientWriteToTun.write(rstPkt)
            clientWriteToTun.flush()

            val deadline = System.currentTimeMillis() + 2_000L
            while (relay.activeSessionCount() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L)
            }
            assertEquals(0, relay.activeSessionCount())
            withTimeout(3_000L) { originJob.join() }
        } finally {
            runCatching { clientWriteToTun.close() }
            runCatching { tunReadsFromClient.close() }
            relay.stopAllSessions()
            relayJob.cancel()
            socksServer.stop()
            runCatching { origin.close() }
            scope.cancel()
            GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false)
            // Verify zero in-use packet slabs leaked across ref-counted segments
            assertEquals(0L, RelayBufferPool.stats().totalInUseBytes)
        }
    }
}
