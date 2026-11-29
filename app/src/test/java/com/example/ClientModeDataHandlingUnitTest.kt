package com.example

import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientTunnelState
import com.example.model.ClientTunnelStatus
import com.example.model.ClientVpnDataSettings
import com.example.model.GatewayConfig
import com.example.network.TunPacketRelay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientModeDataHandlingUnitTest {

    @Test
    fun mtuPresetsComputeExpectedTcpMss() {
        assertEquals(1240, ClientVpnDataSettings(mtu = 1280).effectiveTcpMss())
        assertEquals(1340, ClientVpnDataSettings(mtu = 1380).effectiveTcpMss())
        assertEquals(1380, ClientVpnDataSettings(mtu = 1420).effectiveTcpMss())
        assertEquals(1460, ClientVpnDataSettings(mtu = 1500).effectiveTcpMss())
        // Clamping safety
        assertEquals(1280, ClientVpnDataSettings(mtu = 500).normalizedMtu)
        assertEquals(1500, ClientVpnDataSettings(mtu = 9000).normalizedMtu)
    }

    @Test
    fun synAckOptionsHonorCustomMtuMssUpTo1460() {
        val opts1500 = TunPacketRelay.buildSynAckOptions(mss = 1460, includeWindowScale = true)
        val parsedMss1500 = ((opts1500[2].toInt() and 0xFF) shl 8) or (opts1500[3].toInt() and 0xFF)
        assertEquals(1460, parsedMss1500)

        val opts1280 = TunPacketRelay.buildSynAckOptions(mss = 1240, includeWindowScale = false)
        val parsedMss1280 = ((opts1280[2].toInt() and 0xFF) shl 8) or (opts1280[3].toInt() and 0xFF)
        assertEquals(1240, parsedMss1280)
    }

    @Test
    fun sessionDataLimitCalculationAndThresholdDetection() {
        val unlimited = ClientVpnDataSettings(sessionDataLimitMb = 0)
        assertFalse(unlimited.hasSessionDataLimit)
        assertEquals(0f, unlimited.dataLimitProgress(500_000_000L), 0.0001f)
        assertFalse(unlimited.isDataLimitExceeded(Long.MAX_VALUE))

        val cap500Mb = ClientVpnDataSettings(sessionDataLimitMb = 500)
        assertTrue(cap500Mb.hasSessionDataLimit)
        val expectedBytes = 500L * 1024L * 1024L
        assertEquals(expectedBytes, cap500Mb.sessionDataLimitBytes)
        assertEquals(0.5f, cap500Mb.dataLimitProgress(expectedBytes / 2L), 0.001f)
        assertFalse(cap500Mb.isDataLimitExceeded(expectedBytes - 1L))
        assertTrue(cap500Mb.isDataLimitExceeded(expectedBytes))
        assertEquals(1.0f, cap500Mb.dataLimitProgress(expectedBytes * 2L), 0.0001f)
    }

    @Test
    fun splitTunnelingAlwaysSanitizesSelfPackageAndFallsBackSafely() {
        val selfPkg = "com.aistudio.applet.rxibis"
        val onlySelf = ClientVpnDataSettings(
            splitTunnelMode = ClientSplitTunnelMode.INCLUDE_ONLY,
            splitTunnelPackages = setOf(selfPkg, "  ")
        )
        assertTrue(onlySelf.sanitizedPackages(selfPkg).isEmpty())
        assertEquals(ClientSplitTunnelMode.OFF, onlySelf.effectiveSplitTunnelMode(selfPkg))

        val validExclude = ClientVpnDataSettings(
            splitTunnelMode = ClientSplitTunnelMode.EXCLUDE,
            splitTunnelPackages = setOf(selfPkg, "com.android.chrome", "com.bank.app")
        )
        assertEquals(setOf("com.android.chrome", "com.bank.app"), validExclude.sanitizedPackages(selfPkg))
        assertEquals(ClientSplitTunnelMode.EXCLUDE, validExclude.effectiveSplitTunnelMode(selfPkg))

        assertEquals(ClientSplitTunnelMode.OFF, ClientSplitTunnelMode.fromId("unknown"))
        assertEquals(ClientSplitTunnelMode.INCLUDE_ONLY, ClientSplitTunnelMode.fromId("include_only"))
    }

    @Test
    fun buildIpv4RoutesExcludingHostCoversLanAndPublicWithoutLoopingHost() {
        val hostIp = "192.168.49.1"
        val cidrs = TunPacketRelay.buildIpv4RoutesExcludingIp(hostIp)
        assertTrue("Expected non-empty CIDR list", cidrs.isNotEmpty())

        // Verify alignment & non-overlap
        val ranges = cidrs.map { (ip, prefix) ->
            val base = TunPacketRelay.parseIpv4ToUnsignedLong(ip)!!
            val size = 1L shl (32 - prefix)
            assertEquals("CIDR $ip/$prefix must be aligned", 0L, base and (size - 1L))
            base to (base + size - 1L)
        }.sortedBy { it.first }

        for (i in 1 until ranges.size) {
            assertTrue(
                "CIDR ranges must not overlap",
                ranges[i - 1].second < ranges[i].first
            )
        }

        fun isRouted(ip: String): Boolean {
            val v = TunPacketRelay.parseIpv4ToUnsignedLong(ip)!!
            return ranges.any { (s, e) -> v in s..e }
        }

        // Host IP, loopback, unspecified, and multicast MUST be excluded
        assertFalse("Host IP must never route into TUN", isRouted("192.168.49.1"))
        assertFalse("Loopback must be excluded", isRouted("127.0.0.1"))
        assertFalse("Unspecified 0/8 must be excluded", isRouted("0.0.0.1"))
        assertFalse("Multicast must be excluded", isRouted("224.0.0.251"))

        // Other LAN & public IPs MUST be routed when Bypass LAN is OFF
        assertTrue("Neighbor LAN IP should route into TUN", isRouted("192.168.49.2"))
        assertTrue("Other private LAN IP should route into TUN", isRouted("10.0.0.5"))
        assertTrue("Public Cloudflare IP should route into TUN", isRouted("1.1.1.1"))
        assertTrue("Public Google DNS IP should route into TUN", isRouted("8.8.8.8"))
    }

    @Test
    fun gatewayConfigProjectsClientDataSettingsAndReconnectingState() {
        val cfg = GatewayConfig(
            clientMtu = 1380,
            clientBypassLan = false,
            clientBlockIpv6Leaks = true,
            clientAutoReconnect = true,
            clientQuicFastFailover = false,
            clientMeteredDataSaver = true,
            clientSessionDataLimitMb = 1024,
            clientSplitTunnelMode = ClientSplitTunnelMode.EXCLUDE,
            clientSplitTunnelPackages = setOf("com.spotify.music")
        )
        val settings = cfg.clientDataSettings
        assertEquals(1380, settings.normalizedMtu)
        assertFalse(settings.bypassLan)
        assertTrue(settings.blockIpv6Leaks)
        assertTrue(settings.autoReconnect)
        assertFalse(settings.quicFastFailover)
        assertTrue(settings.meteredDataSaver)
        assertEquals(1024, settings.sessionDataLimitMb)
        assertEquals(ClientSplitTunnelMode.EXCLUDE, settings.splitTunnelMode)
        assertEquals(setOf("com.spotify.music"), settings.splitTunnelPackages)

        val reconnectingState = ClientTunnelState(
            status = ClientTunnelStatus.RECONNECTING,
            tunnelBytesUp = 1000L,
            tunnelBytesDown = 4000L,
            reconnectAttempts = 3
        )
        assertTrue(reconnectingState.isReconnecting)
        assertFalse(reconnectingState.isConnected)
        assertEquals(5000L, reconnectingState.totalSessionBytes)
    }
}
