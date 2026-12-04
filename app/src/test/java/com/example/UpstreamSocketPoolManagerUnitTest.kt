package com.example

import com.example.network.KeepAlivePolicy
import com.example.network.UpstreamPoolKey
import com.example.network.UpstreamSocketPoolManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.Socket

class UpstreamSocketPoolManagerUnitTest {

    private class FakePooledSocket(
        private val availableBytes: Int = 0
    ) : Socket() {
        var closedFlag = false
            private set

        private val stream = ByteArrayInputStream(ByteArray(availableBytes))

        override fun isClosed(): Boolean = closedFlag
        override fun isConnected(): Boolean = true
        override fun isInputShutdown(): Boolean = false
        override fun isOutputShutdown(): Boolean = false
        override fun setSoTimeout(timeout: Int) = Unit
        override fun getInputStream(): InputStream = stream
        override fun close() {
            closedFlag = true
        }
    }

    @Test
    fun perOriginLifoAndCrossOriginLruEvictionWorkCorrectly() {
        var nowMs = 10_000L
        val pool = UpstreamSocketPoolManager(
            maxTotalConnections = 4,
            maxPerOrigin = 2,
            idleTtlMs = 20_000L,
            nowProvider = { nowMs }
        )

        val originA = UpstreamPoolKey("alpha.example", 80, "direct")
        val originB = UpstreamPoolKey("beta.example", 80, "direct")
        val originC = UpstreamPoolKey("gamma.example", 80, "direct")

        val a1 = FakePooledSocket()
        val a2 = FakePooledSocket()
        val a3 = FakePooledSocket()
        assertTrue(pool.release(originA, a1, "1.1.1.1", false))
        assertTrue(pool.release(originA, a2, "1.1.1.1", false))
        // 3rd socket for originA exceeds maxPerOrigin=2 -> evicts oldest a1
        assertTrue(pool.release(originA, a3, "1.1.1.1", false))
        assertTrue(a1.closedFlag)
        assertFalse(a2.closedFlag)
        assertFalse(a3.closedFlag)
        assertEquals(2, pool.totalCount())

        // LIFO borrow returns freshest a3 first, then a2; also keeps originA MRU
        val firstBorrow = pool.borrow(originA)
        assertSame(a3, firstBorrow?.socket)
        assertTrue(pool.release(originA, a3, "1.1.1.1", false))

        // Add originB and touch originA again so originB becomes LRU
        val b1 = FakePooledSocket()
        val b2 = FakePooledSocket()
        assertTrue(pool.release(originB, b1, "2.2.2.2", false))
        assertTrue(pool.release(originB, b2, "2.2.2.2", false))
        assertEquals(4, pool.totalCount())

        // Touch originA so originB is strictly LRU
        val borrowedA = pool.borrow(originA)!!
        assertTrue(pool.release(originA, borrowedA.socket, "1.1.1.1", false))

        // Releasing originC forces global eviction from LRU originB (b1)
        val c1 = FakePooledSocket()
        assertTrue(pool.release(originC, c1, "3.3.3.3", false))
        assertEquals(4, pool.totalCount())
        assertTrue(b1.closedFlag)
        assertFalse(a2.closedFlag)
        assertFalse(a3.closedFlag)
        assertFalse(c1.closedFlag)

        val stats = pool.stats()
        assertTrue(stats.evictedCapacity >= 2L)
        assertEquals(4, stats.peakPooled)
    }

    @Test
    fun keepAliveHeaderParsingAndMaxRequestExhaustionAreHonored() {
        val policy = UpstreamSocketPoolManager.parseKeepAliveHeader(
            listOf(
                "Content-Type" to "text/plain",
                "Keep-Alive" to "timeout=5, max=2"
            )
        )
        assertEquals(5_000L, policy.idleTimeoutMs)
        assertEquals(2, policy.maxRequests)

        var nowMs = 50_000L
        val pool = UpstreamSocketPoolManager(
            maxTotalConnections = 8,
            maxPerOrigin = 4,
            idleTtlMs = 20_000L,
            nowProvider = { nowMs }
        )
        val key = UpstreamPoolKey("api.example", 80, "direct")

        // Server said max=2 on req #1 -> 1 remaining after req #1
        val sock = FakePooledSocket()
        assertTrue(
            pool.release(
                key = key,
                socket = sock,
                connectedIp = "93.184.216.34",
                bypassedNonVpn = false,
                keepAlivePolicy = KeepAlivePolicy(idleTimeoutMs = 5_000L, maxRequests = 1)
            )
        )

        // Within 5s window -> borrow succeeds with remainingRequests = 1
        nowMs += 3_000L
        val entry = pool.borrow(key)
        assertNotNull(entry)
        assertEquals(1, entry!!.remainingRequests)

        // After req #2 completes, remainingRequests becomes 0 -> release refuses to pool
        assertFalse(
            pool.release(
                key = key,
                socket = entry.socket,
                connectedIp = entry.connectedIp,
                bypassedNonVpn = false,
                remainingRequests = 0
            )
        )

        // Test timeout expiration clamped to upstream Keep-Alive timeout=5s (< pool 20s)
        val sock2 = FakePooledSocket()
        assertTrue(
            pool.release(
                key = key,
                socket = sock2,
                connectedIp = "93.184.216.34",
                bypassedNonVpn = false,
                keepAlivePolicy = policy
            )
        )
        nowMs += 5_500L
        assertNull(pool.borrow(key))
        assertTrue(sock2.closedFlag)
        assertTrue(pool.stats().evictedExpired >= 1L)
    }

    @Test
    fun staleDirtySocketsAreRejectedAndClosed() {
        val pool = UpstreamSocketPoolManager()
        val key = UpstreamPoolKey("dirty.example", 80, "direct")

        val dirtyOnRelease = FakePooledSocket(availableBytes = 12)
        assertFalse(pool.release(key, dirtyOnRelease, "1.1.1.1", false))
        assertEquals(0, pool.totalCount())
        assertTrue(pool.stats().evictedStale >= 1L)

        // Closed socket on borrow is skipped & evicted cleanly
        val s1 = FakePooledSocket()
        val s2 = FakePooledSocket()
        assertTrue(pool.release(key, s1, "1.1.1.1", false))
        assertTrue(pool.release(key, s2, "1.1.1.1", false))
        s2.close() // closes remotely after pooling
        val borrowed = pool.borrow(key)
        assertSame(s1, borrowed?.socket)
    }

    @Test
    fun dynamicResizeRouteInvalidationAndStatsTrackAccurately() {
        val pool = UpstreamSocketPoolManager(
            maxTotalConnections = 16,
            maxPerOrigin = 4,
            idleTtlMs = 20_000L
        )
        val directKey = UpstreamPoolKey("a.example", 80, "direct")
        val vpnKey = UpstreamPoolKey("b.example", 80, "upstream_vpn:127.0.0.1:1080:null")

        val sockets = List(6) { idx ->
            FakePooledSocket().also { sock ->
                val targetKey = if (idx < 3) directKey else vpnKey
                assertTrue(pool.release(targetKey, sock, "1.1.1.1", false))
            }
        }
        assertEquals(6, pool.totalCount())

        // Shrink pool to 4 max total -> immediately closes 2 excess sockets
        val shrunk = pool.configure(maxTotalConnections = 4, maxPerOrigin = 2, idleTtlMs = 15_000L)
        assertEquals(2, shrunk)
        assertEquals(4, pool.totalCount())

        // Invalidate only VPN route prefix
        val routeEvicted = pool.invalidateRouteTagPrefix("upstream_vpn:")
        assertEquals(2, routeEvicted)
        assertEquals(2, pool.totalCount())
        assertTrue(sockets[3].closedFlag || sockets[4].closedFlag || sockets[5].closedFlag)

        // Hit & miss rate calculation
        assertNotNull(pool.borrow(directKey))
        assertNotNull(pool.borrow(directKey))
        assertNull(pool.borrow(directKey)) // miss
        val stats = pool.stats()
        assertEquals(2L, stats.hits)
        assertEquals(1L, stats.misses)
        assertEquals(66, stats.hitRatePercent)
        assertEquals(2L, stats.evictedRouteChange)
    }

    @Test
    fun emptyFastPathMaintainsAccurateMissAndPopulationTransitions() {
        val pool = UpstreamSocketPoolManager(
            maxTotalConnections = 12,
            maxPerOrigin = 4,
            idleTtlMs = 20_000L
        )
        val key = UpstreamPoolKey("fast.example", 443, "direct")

        // Empty fast-path operations return 0/null safely and track misses
        assertEquals(0, pool.totalCount())
        assertEquals(0, pool.trim(aggressive = false))
        assertEquals(0, pool.invalidateAllOnNetworkChange())
        assertEquals(0, pool.configure(12, 4, 20_000L))
        assertNull(pool.borrow(key))
        assertEquals(1L, pool.stats().misses)

        // Release transitions poolEmpty=false so borrow succeeds immediately
        val s1 = FakePooledSocket()
        assertTrue(pool.release(key, s1, "9.9.9.9", false))
        assertEquals(1, pool.totalCount())
        assertSame(s1, pool.borrow(key)?.socket)
        assertEquals(0, pool.totalCount())
        assertNull(pool.borrow(key))
        assertEquals(1L, pool.stats().hits)
        assertEquals(2L, pool.stats().misses)
    }
}
