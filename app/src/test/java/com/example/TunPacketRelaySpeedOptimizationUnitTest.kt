package com.example

import com.example.model.GatewayConfig
import com.example.network.DohResolver
import com.example.network.Socks5ProxyServer
import com.example.network.TunPacketRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class TunPacketRelaySpeedOptimizationUnitTest {

    private fun newRelay(): TunPacketRelay = TunPacketRelay(
        hostIp = "127.0.0.1",
        hostSocksPort = 1080,
        hostDnsPort = 5353,
        protectDatagram = { true },
        protectSocket = { true },
        onBytesTransferred = { _, _ -> },
        onDnsForwarded = {},
        onTcpStreamOpened = {}
    )

    private fun newSession(relay: TunPacketRelay, initialWin: Int = 65535, winScale: Int? = 7): TunPacketRelay.TcpSession {
        val clientIp = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val remoteIp = byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34)
        return relay.TcpSession(
            key = TunPacketRelay.buildSessionKey(51234, remoteIp, 443),
            clientIp = clientIp,
            remoteIp = remoteIp,
            clientPort = 51234,
            remotePort = 443,
            initialClientSeq = 1000L,
            peerMssOption = 1420,
            clientWindowScaleOption = winScale,
            initialClientWindow = initialWin
        ).apply {
            serverSeq = (initialServerSeq + 1L) and 0xFFFFFFFFL
            clientAckedSeq = serverSeq
        }
    }

    @Test
    fun tcpSession_supportsOneMegabyteWindowAndTrueZeroWindow() {
        val relay = newRelay()
        val session = newSession(relay)

        session.onClientAck(session.clientAckedSeq, 1024L * 1024L, isPureDupAckCandidate = true)
        assertEquals(1024L * 1024L, session.effectiveSendWindow())

        // Honors true zero window without clamping up to 8 KB floor
        session.onClientAck(session.clientAckedSeq, 0L, isPureDupAckCandidate = true)
        assertEquals(0L, session.effectiveSendWindow())
    }

    @Test
    fun tcpSession_pureDupAckFilterIgnoresUploadDataAndWindowUpdates() {
        val relay = newRelay()
        val session = newSession(relay)
        val baseSeq = session.serverSeq
        session.onClientAck(baseSeq, 512L * 1024L, isPureDupAckCandidate = true)

        val pkt = TunPacketRelay.buildIpv4TcpPacket(
            srcIp = session.remoteIp,
            dstIp = session.clientIp,
            srcPort = session.remotePort,
            dstPort = session.clientPort,
            seqNum = baseSeq,
            ackNum = session.clientNextExpectedSeq,
            flags = TunPacketRelay.TCP_ACK,
            payload = ByteArray(1420)
        )
        session.recordSentSegmentBatch(
            listOf(TunPacketRelay.UnackedSegment(seqStart = baseSeq, payloadLen = 1420, packetBytes = pkt, lastSentMs = 1_000L))
        )

        // Bidirectional upload packets carrying same ACK must NOT trigger fast retransmit
        repeat(5) {
            session.onClientAck(baseSeq, 512L * 1024L, isPureDupAckCandidate = false)
        }
        assertEquals(0, session.dupAckCount)

        // Window-update pure ACKs must NOT trigger fast retransmit either
        session.onClientAck(baseSeq, 520L * 1024L, isPureDupAckCandidate = true)
        session.onClientAck(baseSeq, 528L * 1024L, isPureDupAckCandidate = true)
        session.onClientAck(baseSeq, 536L * 1024L, isPureDupAckCandidate = true)
        assertEquals(0, session.dupAckCount)

        // Three genuine empty duplicate ACKs with unchanged window count toward fast retransmit
        session.onClientAck(baseSeq, 536L * 1024L, isPureDupAckCandidate = true)
        session.onClientAck(baseSeq, 536L * 1024L, isPureDupAckCandidate = true)
        session.onClientAck(baseSeq, 536L * 1024L, isPureDupAckCandidate = true)
        assertEquals(3, session.dupAckCount)
    }

    @Test
    fun tcpSession_atomicWindowWaiterWakesImmediatelyWithout120msStall() = runBlocking {
        val relay = newRelay()
        val session = newSession(relay)
        val baseSeq = session.serverSeq
        session.onClientAck(baseSeq, 1420L, isPureDupAckCandidate = true)

        // Fill full 1420-byte send window
        val pkt = ByteArray(40)
        session.recordSentSegmentBatch(
            listOf(TunPacketRelay.UnackedSegment(seqStart = baseSeq, payloadLen = 1420, packetBytes = pkt, lastSentMs = 1_000L))
        )

        val (availBefore, waiter) = session.prepareWindowWaiterIfNeeded(1420L)
        assertEquals(0L, availBefore)
        assertNotNull(waiter)

        // ACK advances from another thread; waiter completes immediately (well under 120ms)
        val acker = launch(Dispatchers.Default) {
            session.onClientAck((baseSeq + 1420L) and 0xFFFFFFFFL, 1420L, isPureDupAckCandidate = true)
        }
        withTimeout(80L) {
            waiter!!.await()
        }
        acker.join()

        val (availAfter, noWaiter) = session.prepareWindowWaiterIfNeeded(1420L)
        assertEquals(1420L, availAfter)
        assertNull(noWaiter)
    }

    @Test
    fun tcpSession_receiveWindowAvoidsSillyWindowSyndrome() {
        val relay = newRelay()
        val session = newSession(relay, winScale = 7)

        // Empty queue -> full 512 KB >> 7 = 4096 advertised
        assertEquals(4096, session.advertisedReceiveWindow())

        // Leave only 1024 bytes (< effectiveMss 1420) -> advertises 0 (SWS avoidance)
        session.queuedUploadBytes.set(512 * 1024 - 1024)
        assertEquals(0, session.advertisedReceiveWindow())
        assertTrue(session.advertisedZeroWindow)

        // Drain below half -> clears advertisedZeroWindow and advertises > 0
        session.queuedUploadBytes.set(128 * 1024)
        assertTrue(session.advertisedReceiveWindow() > 0)
        assertTrue(!session.advertisedZeroWindow)
    }

    @Test
    fun socks5ProxyServer_acceptsPipelinedGreetingAndIpv4ConnectInSingleWrite() = runBlocking {
        val origin = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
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
        try {
            val originJob = launch(Dispatchers.IO) {
                origin.accept().use { remote ->
                    val buf = ByteArray(4)
                    val n = remote.getInputStream().read(buf)
                    if (n == 4) {
                        remote.getOutputStream().write("PONG".toByteArray())
                        remote.getOutputStream().flush()
                    }
                }
            }

            Socket("127.0.0.1", socksPort).use { client ->
                client.soTimeout = 3_000
                val out = client.getOutputStream()
                val inp = client.getInputStream()

                // Send pipelined 3-byte greeting + 10-byte IPv4 CONNECT + 4-byte payload in ONE write
                val pipelined = ByteArray(17)
                pipelined[0] = 0x05; pipelined[1] = 0x01; pipelined[2] = 0x00
                pipelined[3] = 0x05; pipelined[4] = 0x01; pipelined[5] = 0x00; pipelined[6] = 0x01
                pipelined[7] = 127; pipelined[8] = 0; pipelined[9] = 0; pipelined[10] = 1
                pipelined[11] = ((origin.localPort ushr 8) and 0xFF).toByte()
                pipelined[12] = (origin.localPort and 0xFF).toByte()
                "PING".toByteArray().copyInto(pipelined, destinationOffset = 13)
                out.write(pipelined)
                out.flush()

                // Greeting reply (2) + CONNECT IPv4 reply (10) + origin "PONG" (4)
                val reply = ByteArray(16)
                var read = 0
                while (read < reply.size) {
                    val n = inp.read(reply, read, reply.size - read)
                    if (n <= 0) break
                    read += n
                }
                assertEquals(16, read)
                assertEquals(0x05.toByte(), reply[0])
                assertEquals(0x00.toByte(), reply[1])
                assertEquals(0x05.toByte(), reply[2])
                assertEquals(0x00.toByte(), reply[3])
                assertEquals("PONG", String(reply, 12, 4, Charsets.US_ASCII))
            }
            originJob.join()
        } finally {
            socksServer.stop()
            origin.close()
            scope.cancel()
        }
    }
}
