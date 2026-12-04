package com.example

import com.example.model.ClientPriority
import com.example.model.ClientQosLane
import com.example.model.GatewayStatus
import com.example.model.ProtocolType
import com.example.model.ThroughputProfile
import com.example.network.FairQosScheduler
import com.example.network.GatewayTelemetryStore
import com.example.network.RelayBackpressureController
import com.example.network.TunPacketRelay
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HotPathOptimizationUnitTest {

    @Before
    fun setUp() {
        FairQosScheduler.resetForTest()
        RelayBackpressureController.resetForTest()
    }

    @After
    fun tearDown() {
        FairQosScheduler.resetForTest()
        RelayBackpressureController.resetForTest()
    }

    @Test
    fun fairQosScheduler_handleOverloadMatchesStringOverloadAndReusesCachedDecisions() {
        var nowMs = 10_000L
        FairQosScheduler.clockMillisProvider = { nowMs }
        FairQosScheduler.configure(
            enabled = true,
            profile = ThroughputProfile.MAX_THROUGHPUT,
            priorities = mapOf("192.168.49.10" to ClientPriority.HIGH)
        )

        val handle = FairQosScheduler.resolveClientHandle(" 192.168.49.10 ")
        val fast1 = FairQosScheduler.evaluateBeforeRead(
            handle = handle,
            streamTotalBytes = 4 * 1024L,
            lastChunkBytes = 2048,
            requestedChunkBytes = 16 * 1024
        )
        val fast2 = FairQosScheduler.evaluateBeforeRead(
            clientIp = "192.168.49.10",
            streamTotalBytes = 4 * 1024L,
            lastChunkBytes = 2048,
            requestedChunkBytes = 16 * 1024
        )
        assertEquals(ClientQosLane.FAST_LANE, fast1.lane)
        assertEquals(fast2, fast1)
        assertSame("Common 16 KB fast-lane decision should reuse cached instance", fast1, fast2)

        val full1 = FairQosScheduler.evaluateBeforeRead(
            handle = handle,
            streamTotalBytes = 128 * 1024L,
            lastChunkBytes = 16 * 1024,
            requestedChunkBytes = 64 * 1024
        )
        val full2 = FairQosScheduler.evaluateBeforeRead(
            handle = handle,
            streamTotalBytes = 256 * 1024L,
            lastChunkBytes = 16 * 1024,
            requestedChunkBytes = 64 * 1024
        )
        assertEquals(ClientQosLane.FULL_SPEED, full1.lane)
        assertSame("Common 64 KB full-speed decision should reuse cached instance", full1, full2)

        FairQosScheduler.onBytesTransferred(handle, 32_768)
        assertEquals(32_768L, FairQosScheduler.currentWindowRateForTest("192.168.49.10"))
    }

    @Test
    fun backpressureController_handleOverloadTracksAndReleasesWithoutMapLookups() = kotlinx.coroutines.runBlocking {
        val handle = RelayBackpressureController.resolveClientHandle("192.168.49.20")
        val permit1 = RelayBackpressureController.acquireReadBudget(
            requestedBytes = 16 * 1024,
            handle = handle,
            isFastLane = false
        )
        assertEquals(16 * 1024, permit1.allowedChunkBytes)
        assertEquals(16 * 1024, permit1.reservedBytes)
        assertEquals(16 * 1024L, RelayBackpressureController.stats().inFlightBytes)

        RelayBackpressureController.releaseWriteBudget(permit1.reservedBytes, handle)
        assertEquals(0L, RelayBackpressureController.stats().inFlightBytes)

        val permit2 = RelayBackpressureController.acquireReadBudget(
            requestedBytes = 16 * 1024,
            handle = handle,
            isFastLane = false
        )
        assertSame("Normal 16 KB read permit should reuse cached instance", permit1, permit2)
        RelayBackpressureController.releaseWriteBudget(permit2.reservedBytes, handle)
        assertEquals(0L, RelayBackpressureController.stats().inFlightBytes)
    }

    @Test
    fun telemetryStore_byteRecorderAndIdleSkipBehavior() {
        GatewayTelemetryStore.loopbackIsolationEnabled = false
        GatewayTelemetryStore.setStatus(GatewayStatus.STOPPED)
        // Drain any pending dirty state with a forced publish
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false))
        // Second forced publish settles zero rates & clears dirty flag
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false))

        // Idle ticks 1..4 should skip redundant snapshot rebuilds when allowIdleSkip = true
        assertFalse(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        assertFalse(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        assertFalse(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        assertFalse(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        // 5th idle tick emits for uptime refresh
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))

        // New byte traffic via ClientByteRecorder wakes immediately on next tick
        val testIp = "192.168.49.91"
        val beforeUp = GatewayTelemetryStore.telemetry.value.totalBytesUp
        val beforeDown = GatewayTelemetryStore.telemetry.value.totalBytesDown
        val recorder = GatewayTelemetryStore.resolveByteRecorder(testIp)
        recorder.record(upBytes = 4096L, downBytes = 8192L)

        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        val snap = GatewayTelemetryStore.telemetry.value
        assertEquals(beforeUp + 4096L, snap.totalBytesUp)
        assertEquals(beforeDown + 8192L, snap.totalBytesDown)
        assertEquals(4096L, snap.currentUpBps)
        assertEquals(8192L, snap.currentDownBps)

        // Connection open/close marks dirty so idle-skip immediately publishes state transition
        GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false)
        GatewayTelemetryStore.onConnectionOpened(testIp, ProtocolType.HTTPS, "example.com:443")
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        GatewayTelemetryStore.onConnectionClosed(testIp)
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
    }

    @Test
    fun tunPacketRelay_zeroAllocControlEncodersMatchAllocatingBuilders() {
        val srcIp = byteArrayOf(10, 0, 0, 2)
        val dstIp = byteArrayOf(1, 1, 1, 1)

        val scratch = ByteArray(40)
        val len = TunPacketRelay.writeIpv4TcpPacketInto(
            out = scratch,
            srcIp = srcIp,
            dstIp = dstIp,
            srcPort = 54321,
            dstPort = 443,
            seqNum = 1000L,
            ackNum = 2000L,
            flags = TunPacketRelay.TCP_ACK,
            windowSize = 32768
        )
        assertEquals(40, len)

        val parsed = TunPacketRelay.parseIpv4TcpPacket(scratch, len)
        assertTrue(parsed != null)
        assertArrayEquals(srcIp, parsed!!.srcIp)
        assertArrayEquals(dstIp, parsed.dstIp)
        assertEquals(54321, parsed.srcPort)
        assertEquals(443, parsed.dstPort)
        assertEquals(1000L, parsed.seqNum)
        assertEquals(2000L, parsed.ackNum)
        assertEquals(TunPacketRelay.TCP_ACK, parsed.flags)
        assertEquals(32768, parsed.windowSize)
        // Verify valid IPv4 header checksum (recomputing over header including checksum yields 0)
        assertEquals(0, TunPacketRelay.computeOnesComplementChecksum(scratch, 0, 20))
        // Verify valid TCP checksum (recomputing over pseudo-header + segment yields 0)
        assertEquals(
            0,
            TunPacketRelay.computeTransportChecksum(
                srcIp = srcIp,
                dstIp = dstIp,
                protocol = TunPacketRelay.PROTOCOL_TCP,
                segment = scratch,
                segmentOffset = 20,
                segmentLen = 20
            )
        )

        // Verify ICMP Port Unreachable zero-allocation encoder
        val udpOrig = ByteArray(36)
        udpOrig[0] = 0x45
        udpOrig[2] = 0x00
        udpOrig[3] = 36
        udpOrig[9] = TunPacketRelay.PROTOCOL_UDP.toByte()
        System.arraycopy(srcIp, 0, udpOrig, 12, 4)
        System.arraycopy(dstIp, 0, udpOrig, 16, 4)
        udpOrig[22] = 0x01 // dst port 443 (0x01BB)
        udpOrig[23] = 0xBB.toByte()

        val icmpScratch = ByteArray(96)
        val icmpLen = TunPacketRelay.writeIpv4IcmpPortUnreachableInto(udpOrig, udpOrig.size, icmpScratch)
        assertEquals(20 + 8 + 28, icmpLen)
        assertEquals(TunPacketRelay.PROTOCOL_ICMP, icmpScratch[9].toInt() and 0xFF)
        assertEquals(3, icmpScratch[20].toInt() and 0xFF) // Type 3
        assertEquals(3, icmpScratch[21].toInt() and 0xFF) // Code 3
        assertEquals(0, TunPacketRelay.computeOnesComplementChecksum(icmpScratch, 0, 20))
        assertEquals(0, TunPacketRelay.computeOnesComplementChecksum(icmpScratch, 20, icmpLen - 20))
    }

    @Test
    fun telemetryStore_updateDnsCacheSizeBatchesNonZeroAndFlushesZeroImmediately() {
        GatewayTelemetryStore.updateDnsCacheSize(0)
        GatewayTelemetryStore.publishSecondTick(allowIdleSkip = false)
        assertEquals(0, GatewayTelemetryStore.telemetry.value.dnsCacheEntries)

        GatewayTelemetryStore.updateDnsCacheSize(42)
        // Non-zero update is batched until the 1Hz tick publishes it
        assertTrue(GatewayTelemetryStore.publishSecondTick(allowIdleSkip = true))
        assertEquals(42, GatewayTelemetryStore.telemetry.value.dnsCacheEntries)

        // Explicit flush to 0 updates the telemetry snapshot immediately
        GatewayTelemetryStore.updateDnsCacheSize(0)
        assertEquals(0, GatewayTelemetryStore.telemetry.value.dnsCacheEntries)
    }
}
