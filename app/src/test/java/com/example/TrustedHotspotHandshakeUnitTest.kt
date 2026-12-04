package com.example

import com.example.model.GatewayConfig
import com.example.model.TrustedHotspotRule
import com.example.network.TrustedHotspotMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustedHotspotHandshakeUnitTest {

    @Test
    fun gatewayConfigDefaultsKeepAutoHandshakeOffAndPreserveOptionalCount() {
        val defaults = GatewayConfig()
        assertFalse(defaults.trustedHotspotAutoHandshakeEnabled)
        assertTrue(defaults.trustRelayGateDirectHotspots)
        assertTrue(defaults.trustedHotspots.isEmpty())
        assertEquals(0, defaults.activeOptionalFeaturesCount)
    }

    @Test
    fun normalizeSsidAndBssidStripQuotesAndRejectInvalidPlaceholders() {
        assertEquals("HomeHotspot", TrustedHotspotMatcher.normalizeSsid("\"HomeHotspot\""))
        assertEquals("DIRECT-RG-Pixel", TrustedHotspotMatcher.normalizeSsid(" DIRECT-RG-Pixel "))
        assertNull(TrustedHotspotMatcher.normalizeSsid("<unknown ssid>"))
        assertNull(TrustedHotspotMatcher.normalizeSsid("0x"))
        assertNull(TrustedHotspotMatcher.normalizeSsid("   "))

        assertEquals("AA:BB:CC:DD:EE:FF", TrustedHotspotMatcher.normalizeBssid("aa-bb-cc-dd-ee-ff"))
        assertNull(TrustedHotspotMatcher.normalizeBssid("02:00:00:00:00:00"))
        assertNull(TrustedHotspotMatcher.normalizeBssid("00:00:00:00:00:00"))
        assertNull(TrustedHotspotMatcher.normalizeBssid("FF:FF:FF:FF:FF:FF"))
        assertNull(TrustedHotspotMatcher.normalizeBssid("not-a-mac"))
    }

    @Test
    fun validateAndBuildRuleEnforcesSsidBssidAndPrivateIpv4() {
        val (validRule, validErr) = TrustedHotspotMatcher.validateAndBuildRule(
            rawSsid = "\"TravelRouter5G\"",
            rawBssid = "12:34:56:78:9a:bc",
            rawPreferredHostIp = "192.168.43.1",
            note = "Phone hotspot"
        )
        assertNull(validErr)
        assertNotNull(validRule)
        assertEquals("TravelRouter5G", validRule!!.normalizedSsid)
        assertEquals("12:34:56:78:9A:BC", validRule.normalizedBssid)
        assertEquals("192.168.43.1", validRule.preferredHostIp)

        val (blankRule, blankErr) = TrustedHotspotMatcher.validateAndBuildRule("<unknown ssid>")
        assertNull(blankRule)
        assertNotNull(blankErr)

        val (badIpRule, badIpErr) = TrustedHotspotMatcher.validateAndBuildRule(
            rawSsid = "OfficeWifi",
            rawPreferredHostIp = "8.8.8.8"
        )
        assertNull(badIpRule)
        assertNotNull(badIpErr)
    }

    @Test
    fun findMatchingRulePrefersBssidPinAndSupportsRelayGateDirectPrefix() {
        val bssidPinned = TrustedHotspotRule(
            ssid = "RelayHotspot",
            bssid = "AA:BB:CC:11:22:33",
            preferredHostIp = "192.168.43.1"
        )
        val ssidWildcard = TrustedHotspotRule(
            ssid = "BackupHotspot"
        )
        val rules = listOf(bssidPinned, ssidWildcard)

        // Matching SSID + matching BSSID succeeds
        assertEquals(
            bssidPinned,
            TrustedHotspotMatcher.findMatchingRule(
                ssid = "\"RelayHotspot\"",
                bssid = "aa:bb:cc:11:22:33",
                rules = rules,
                trustRelayGateDirectHotspots = true
            )
        )

        // Spoofed BSSID must NOT match BSSID-pinned rule
        assertNull(
            TrustedHotspotMatcher.findMatchingRule(
                ssid = "RelayHotspot",
                bssid = "AA:BB:CC:99:99:99",
                rules = rules,
                trustRelayGateDirectHotspots = true
            )
        )

        // Unpinned rule matches any valid/absent BSSID
        assertEquals(
            ssidWildcard,
            TrustedHotspotMatcher.findMatchingRule(
                ssid = "backuphotspot",
                bssid = null,
                rules = rules,
                trustRelayGateDirectHotspots = false
            )
        )

        // Built-in DIRECT-RG-* prefix auto-matches when enabled
        val directMatch = TrustedHotspotMatcher.findMatchingRule(
            ssid = "DIRECT-RG-Pixel9",
            bssid = null,
            rules = rules,
            trustRelayGateDirectHotspots = true
        )
        assertNotNull(directMatch)
        assertEquals("192.168.49.1", directMatch!!.preferredHostIp)

        // Disabled DIRECT-RG-* prefix does not auto-match unless explicitly added
        assertNull(
            TrustedHotspotMatcher.findMatchingRule(
                ssid = "DIRECT-RG-Pixel9",
                bssid = null,
                rules = rules,
                trustRelayGateDirectHotspots = false
            )
        )
    }

    @Test
    fun handshakeGateRespectsHostGatewayActiveStateConnectedStateAndCooldown() {
        val rule = TrustedHotspotRule(ssid = "DIRECT-RG-Host")
        val now = 100_000L

        assertTrue(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = false,
                isConnectingOrReconnecting = false,
                hostGatewayActive = false,
                lastHandshakeAttemptMs = 0L,
                nowMs = now
            )
        )

        // Host Gateway running on same phone -> skip Client handshake
        assertFalse(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = false,
                isConnectingOrReconnecting = false,
                hostGatewayActive = true,
                lastHandshakeAttemptMs = 0L,
                nowMs = now
            )
        )

        // Already connected or connecting -> skip
        assertFalse(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = true,
                isConnectingOrReconnecting = false,
                hostGatewayActive = false,
                lastHandshakeAttemptMs = 0L,
                nowMs = now
            )
        )
        assertFalse(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = false,
                isConnectingOrReconnecting = true,
                hostGatewayActive = false,
                lastHandshakeAttemptMs = 0L,
                nowMs = now
            )
        )

        // Recent attempt within cooldown -> gated unless bypassCooldown is true
        assertFalse(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = false,
                isConnectingOrReconnecting = false,
                hostGatewayActive = false,
                lastHandshakeAttemptMs = now - 2_000L,
                nowMs = now,
                bypassCooldown = false
            )
        )
        assertTrue(
            TrustedHotspotMatcher.shouldAttemptHandshake(
                matchedRule = rule,
                alreadyConnected = false,
                isConnectingOrReconnecting = false,
                hostGatewayActive = false,
                lastHandshakeAttemptMs = now - 2_000L,
                nowMs = now,
                bypassCooldown = true
            )
        )
    }

    @Test
    fun adaptiveScanIntervalBalancesResponsivenessAndBattery() {
        assertEquals(
            TrustedHotspotMatcher.SCAN_INTERVAL_ACTIVE_MS,
            TrustedHotspotMatcher.computeScanIntervalMs(
                isScreenInteractive = true,
                isTunnelConnected = false,
                isWifiEnabled = true
            )
        )
        assertEquals(
            TrustedHotspotMatcher.SCAN_INTERVAL_IDLE_SCREEN_OFF_MS,
            TrustedHotspotMatcher.computeScanIntervalMs(
                isScreenInteractive = false,
                isTunnelConnected = false,
                isWifiEnabled = true
            )
        )
        assertEquals(
            TrustedHotspotMatcher.SCAN_INTERVAL_CONNECTED_MS,
            TrustedHotspotMatcher.computeScanIntervalMs(
                isScreenInteractive = true,
                isTunnelConnected = true,
                isWifiEnabled = true
            )
        )
        assertEquals(
            TrustedHotspotMatcher.SCAN_INTERVAL_IDLE_SCREEN_OFF_MS,
            TrustedHotspotMatcher.computeScanIntervalMs(
                isScreenInteractive = true,
                isTunnelConnected = false,
                isWifiEnabled = false
            )
        )
    }
}
