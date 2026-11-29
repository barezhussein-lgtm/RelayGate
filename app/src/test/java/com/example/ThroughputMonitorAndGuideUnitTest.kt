package com.example

import com.example.model.ConnectedClient
import com.example.model.ProtocolType
import com.example.model.ThroughputSample
import com.example.ui.components.ThroughputDirectionFilter
import com.example.ui.components.ThroughputMonitorAnalytics
import com.example.ui.screens.GuideCategory
import com.example.ui.screens.RelayGateGuideCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThroughputMonitorAndGuideUnitTest {

    @Test
    fun computeClientSharesRanksDevicesAndSumsToOne() {
        val clients = listOf(
            sampleClient("192.168.49.10", hostname = "Pixel 9", down = 600_000L, up = 150_000L, colorIndex = 0),
            sampleClient("192.168.49.11", hostname = null, down = 200_000L, up = 50_000L, colorIndex = 1),
            sampleClient("192.168.49.12", hostname = "Idle Node", down = 0L, up = 0L, colorIndex = 2)
        )

        val shares = ThroughputMonitorAnalytics.computeClientShares(clients)
        assertEquals(2, shares.size)
        assertEquals("Pixel 9", shares[0].displayLabel)
        assertEquals(0.75f, shares[0].shareFraction, 0.001f)
        assertEquals("192.168.49.11", shares[1].displayLabel)
        assertEquals(0.25f, shares[1].shareFraction, 0.001f)
        assertEquals(1.0f, shares.sumOf { it.shareFraction.toDouble() }.toFloat(), 0.001f)
    }

    @Test
    fun sampleValueRespectsDirectionFilterAndPeakScaling() {
        val s1 = ThroughputSample(timestampMillis = 1000L, upBytesPerSec = 4_000L, downBytesPerSec = 12_000L)
        val s2 = ThroughputSample(timestampMillis = 2000L, upBytesPerSec = 8_000L, downBytesPerSec = 20_000L)

        assertEquals(16_000L, ThroughputMonitorAnalytics.sampleValue(s1, ThroughputDirectionFilter.TOTAL))
        assertEquals(12_000L, ThroughputMonitorAnalytics.sampleValue(s1, ThroughputDirectionFilter.DOWNLOAD))
        assertEquals(4_000L, ThroughputMonitorAnalytics.sampleValue(s1, ThroughputDirectionFilter.UPLOAD))

        val client = sampleClient(
            ip = "192.168.49.20",
            hostname = "Laptop",
            down = 100_000L,
            up = 20_000L,
            history = listOf(s1, s2)
        )
        assertEquals(
            28_000L,
            ThroughputMonitorAnalytics.computePeakRateBps(
                gatewayHistory = emptyList(),
                visibleClients = listOf(client),
                direction = ThroughputDirectionFilter.TOTAL,
                focusedClient = null
            )
        )
        assertEquals(
            8_000L,
            ThroughputMonitorAnalytics.computePeakRateBps(
                gatewayHistory = emptyList(),
                visibleClients = listOf(client),
                direction = ThroughputDirectionFilter.UPLOAD,
                focusedClient = client
            )
        )
        // Fallback to gateway history when no per-client history is present yet
        assertEquals(
            20_000L,
            ThroughputMonitorAnalytics.computePeakRateBps(
                gatewayHistory = listOf(s1, s2),
                visibleClients = emptyList(),
                direction = ThroughputDirectionFilter.DOWNLOAD,
                focusedClient = null
            )
        )
    }

    @Test
    fun guideCatalogFiltersByCategoryAndQuery() {
        assertTrue(RelayGateGuideCatalog.topics.size >= 8)

        val mtuMatches = RelayGateGuideCatalog.filterTopics("MTU", GuideCategory.ALL)
        assertTrue(mtuMatches.any { it.id == "client_data_handling" })

        val qosMatches = RelayGateGuideCatalog.filterTopics("QoS", GuideCategory.MONITOR)
        assertTrue(qosMatches.any { it.id == "fair_qos" })

        val splitMatches = RelayGateGuideCatalog.filterTopics("Split Tunneling", GuideCategory.CLIENT_VPN)
        assertEquals(1, splitMatches.size)
        assertEquals("split_tunneling", splitMatches.first().id)

        val noMatches = RelayGateGuideCatalog.filterTopics("nonexistent_xyz_term", GuideCategory.ALL)
        assertTrue(noMatches.isEmpty())
    }

    private fun sampleClient(
        ip: String,
        hostname: String? = null,
        down: Long,
        up: Long,
        colorIndex: Int = 0,
        history: List<ThroughputSample> = emptyList()
    ): ConnectedClient = ConnectedClient(
        ipAddress = ip,
        activeConnections = 2,
        totalBytesUp = up,
        totalBytesDown = down,
        currentUpBps = up / 10L,
        currentDownBps = down / 10L,
        bandwidthHistory = history,
        protocols = setOf(ProtocolType.HTTPS),
        lastHost = "example.com",
        lastSeenMillis = System.currentTimeMillis(),
        colorIndex = colorIndex,
        hostname = hostname
    )
}
