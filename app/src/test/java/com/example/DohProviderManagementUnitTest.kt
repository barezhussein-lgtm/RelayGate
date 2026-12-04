package com.example

import com.example.model.CustomDohProviderEntry
import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.network.ProxySecurityGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DohProviderManagementUnitTest {

    @Test
    fun builtInProvidersHaveValidHttpsUrlsAndPublicBootstrapIps() {
        val presets = DohProvider.builtInPresets
        assertTrue(presets.contains(DohProvider.CLOUDFLARE))
        assertTrue(presets.contains(DohProvider.GOOGLE))
        assertTrue(presets.contains(DohProvider.QUAD9))
        assertTrue(presets.contains(DohProvider.ADGUARD))
        assertEquals(DohProvider.CLOUDFLARE, DohProvider.fromId("mullvad"))

        presets.forEach { provider ->
            assertNull(
                "Built-in provider ${provider.id} must have a valid HTTPS DoH URL",
                ProxySecurityGuard.validateDohEndpointUrl(provider.url)
            )
            val (ips, err) = ProxySecurityGuard.parseAndValidateDohBootstrapIps(
                provider.bootstrapIps.joinToString(",")
            )
            assertNull("Built-in bootstrap IPs for ${provider.id} must be valid", err)
            assertEquals(provider.bootstrapIps.size, ips.size)
        }
    }

    @Test
    fun validateDohEndpointUrlRejectsUnsafeAndPrivateTargets() {
        val rejected = listOf(
            "",
            "http://cloudflare-dns.com/dns-query",
            "javascript:alert(1)",
            "https://user:secret@dns.google/dns-query",
            "https://localhost/dns-query",
            "https://sub.localhost/dns-query",
            "https://router.local/dns-query",
            "https://127.0.0.1/dns-query",
            "https://169.254.169.254/latest/meta-data/",
            "https://10.0.0.1/dns-query",
            "https://172.16.5.4/dns-query",
            "https://192.168.1.1/dns-query",
            "https://[::1]/dns-query",
            "https://[fd00::1]/dns-query",
            "https://dns.google/dns-query\r\nX-Injected: 1",
            "https://dns.google/dns query"
        )
        rejected.forEach { url ->
            assertNotNull(
                "Expected URL to be rejected: $url",
                ProxySecurityGuard.validateDohEndpointUrl(url)
            )
        }

        val accepted = listOf(
            "https://cloudflare-dns.com/dns-query",
            "https://dns.google/dns-query",
            "https://dns.quad9.net/dns-query",
            "https://dns.nextdns.io/abc123",
            "https://freedns.controld.com/p2"
        )
        accepted.forEach { url ->
            assertNull(
                "Expected URL to be accepted: $url",
                ProxySecurityGuard.validateDohEndpointUrl(url)
            )
        }
    }

    @Test
    fun bootstrapIpParserAcceptsPublicIpv4AndRejectsPrivateOrExcessive() {
        val (validIps, validErr) = ProxySecurityGuard.parseAndValidateDohBootstrapIps("45.90.28.0, 45.90.30.0")
        assertNull(validErr)
        assertEquals(listOf("45.90.28.0", "45.90.30.0"), validIps)

        assertNotNull(ProxySecurityGuard.parseAndValidateDohBootstrapIps("127.0.0.1").second)
        assertNotNull(ProxySecurityGuard.parseAndValidateDohBootstrapIps("192.168.49.1").second)
        assertNotNull(ProxySecurityGuard.parseAndValidateDohBootstrapIps("10.0.0.5").second)
        assertNotNull(ProxySecurityGuard.parseAndValidateDohBootstrapIps("169.254.169.254").second)
        assertNotNull(ProxySecurityGuard.parseAndValidateDohBootstrapIps("not-an-ip").second)
        assertNotNull(
            ProxySecurityGuard.parseAndValidateDohBootstrapIps("1.1.1.1, 8.8.8.8, 9.9.9.9, 1.0.0.1, 8.8.4.4").second
        )
    }

    @Test
    fun gatewayConfigResolvesActiveBuiltInAndCustomDohProviders() {
        val customA = CustomDohProviderEntry(
            id = "custom_1",
            name = "My NextDNS",
            url = "https://dns.nextdns.io/a1b2c3",
            bootstrapIps = listOf("45.90.28.0")
        )
        val customB = CustomDohProviderEntry(
            id = "custom_2",
            name = "Control D",
            url = "https://freedns.controld.com/p2"
        )

        val quad9Config = GatewayConfig(
            dohProvider = DohProvider.QUAD9,
            customDohProviders = listOf(customA, customB)
        )
        assertEquals(DohProvider.QUAD9.url, quad9Config.effectiveDohUrl())
        assertEquals("Quad9", quad9Config.effectiveDohDisplayName())
        assertNull(quad9Config.activeCustomDohProvider())

        val customConfig = quad9Config.copy(
            dohProvider = DohProvider.CUSTOM,
            customDohUrl = customB.url,
            activeCustomDohProviderId = customB.id
        )
        assertEquals(customB.url, customConfig.effectiveDohUrl())
        assertEquals("Control D", customConfig.effectiveDohDisplayName())
        assertEquals(customB, customConfig.activeCustomDohProvider())
    }

    @Test
    fun sanitizeDohProviderNameStripsDelimitersAndControlChars() {
        val sanitized = ProxySecurityGuard.sanitizeDohProviderName("  Next|DNS\r\nProfile\t1  ")
        assertEquals("Next DNS Profile 1", sanitized)
    }
}
