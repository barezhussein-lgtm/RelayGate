package com.example

import com.example.model.AppRole
import com.example.model.ClientSplitTunnelMode
import com.example.model.GatewayConfig
import com.example.ui.navDestinationsForRole
import com.example.ui.screens.SettingsCatalog
import com.example.ui.screens.SettingsCategory
import com.example.ui.screens.SettingsRoleScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHubUnitTest {

    @Test
    fun sectionsForRole_partitionsAllTenCategoriesWithoutDuplicatesOrOmissions() {
        for (role in AppRole.entries) {
            val sections = SettingsCatalog.sectionsForRole(role)
            val combined = sections.primaryCategories + sections.sharedCategories + sections.inactiveCategories
            assertEquals(SettingsCategory.entries.size, combined.size)
            assertEquals(SettingsCategory.entries.toSet(), combined.toSet())
        }
    }

    @Test
    fun sectionsForRole_prioritizesActiveRoleAndTucksInactiveRoleAway() {
        val hostSections = SettingsCatalog.sectionsForRole(AppRole.HOST)
        assertTrue(hostSections.primaryCategories.all { it.scope == SettingsRoleScope.HOST })
        assertTrue(hostSections.sharedCategories.all { it.scope == SettingsRoleScope.SHARED })
        assertTrue(hostSections.inactiveCategories.all { it.scope == SettingsRoleScope.CLIENT })
        assertEquals(SettingsCategory.HOST_PORTS_BINDING, SettingsCatalog.defaultCategoryForRole(AppRole.HOST))

        val clientSections = SettingsCatalog.sectionsForRole(AppRole.CLIENT)
        assertTrue(clientSections.primaryCategories.all { it.scope == SettingsRoleScope.CLIENT })
        assertTrue(clientSections.sharedCategories.all { it.scope == SettingsRoleScope.SHARED })
        assertTrue(clientSections.inactiveCategories.all { it.scope == SettingsRoleScope.HOST })
        assertEquals(SettingsCategory.CLIENT_TUNNEL_DATA, SettingsCatalog.defaultCategoryForRole(AppRole.CLIENT))
    }

    @Test
    fun quickToggles_differByRoleAndReflectConfigState() {
        val config = GatewayConfig(
            autoTuningEnabled = true,
            proxyDnsViaDoh = true,
            requireVpnKillSwitch = true,
            trustedHotspotAutoHandshakeEnabled = true,
            clientBlockIpv6Leaks = false
        )

        val hostToggles = SettingsCatalog.quickToggles(AppRole.HOST, config)
        assertTrue(hostToggles.any { it.id == "qt_kill_switch" && it.checked })
        assertTrue(hostToggles.any { it.id == "qt_force_doh" && it.checked })
        assertTrue(hostToggles.any { it.id == "qt_auto_tune" && it.checked })
        assertFalse(hostToggles.any { it.id == "qt_trusted_hotspot" })

        val clientToggles = SettingsCatalog.quickToggles(AppRole.CLIENT, config)
        assertTrue(clientToggles.any { it.id == "qt_trusted_hotspot" && it.checked })
        assertTrue(clientToggles.any { it.id == "qt_client_ipv6" && !it.checked })
        assertFalse(clientToggles.any { it.id == "qt_kill_switch" })
    }

    @Test
    fun searchEntries_matchMultiTokenQueriesAndOrderByActiveRole() {
        val config = GatewayConfig(
            autoTuningEnabled = true,
            amoledDarkWhenSystem = true,
            requireVpnKillSwitch = true,
            qosEnabled = true
        )

        val hostEntries = SettingsCatalog.buildSearchEntries(config, AppRole.HOST, isIgnoringBatteryOptimizations = false)
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "amoled").any { it.category == SettingsCategory.SHARED_APPEARANCE })
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "kill switch").any { it.category == SettingsCategory.HOST_ACCESS_SECURITY })
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "mtu").any { it.category == SettingsCategory.CLIENT_TUNNEL_DATA })
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "battery").any { it.category == SettingsCategory.SHARED_SYSTEM_RESET })
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "qos").any { it.category == SettingsCategory.HOST_UPSTREAM_ENGINES })
        assertTrue(SettingsCatalog.filterSearchEntries(hostEntries, "").isEmpty())

        // In Client Mode, Auto-Tuning routes into CLIENT_TUNING_DNS and Client entries sort before Host entries.
        val clientEntries = SettingsCatalog.buildSearchEntries(config, AppRole.CLIENT, isIgnoringBatteryOptimizations = true)
        val firstHostIdx = clientEntries.indexOfFirst { it.category.scope == SettingsRoleScope.HOST }
        val lastClientIdx = clientEntries.indexOfLast { it.category.scope == SettingsRoleScope.CLIENT }
        assertTrue(lastClientIdx in 0 until firstHostIdx)
        val autoTuneEntry = clientEntries.first { it.id == "auto_tuning_toggle" }
        assertEquals(SettingsCategory.CLIENT_TUNING_DNS, autoTuneEntry.category)
    }

    @Test
    fun categorySummaryAndBadges_reflectLiveConfiguration() {
        val config = GatewayConfig(
            httpPort = 8081,
            socksPort = 1081,
            dnsPort = 5354,
            clientSplitTunnelMode = ClientSplitTunnelMode.EXCLUDE,
            clientSplitTunnelPackages = setOf("com.bank.app", "com.cast.app"),
            trustedHotspotAutoHandshakeEnabled = true,
            autoTuningEnabled = true
        )

        assertEquals("CUSTOM", SettingsCatalog.categoryBadge(SettingsCategory.HOST_PORTS_BINDING, config))
        assertEquals("2", SettingsCatalog.categoryBadge(SettingsCategory.CLIENT_SPLIT_TUNNELING, config))
        assertEquals("ON", SettingsCatalog.categoryBadge(SettingsCategory.CLIENT_TRUSTED_HOTSPOTS, config))
        assertTrue(SettingsCatalog.categorySummary(SettingsCategory.CLIENT_SPLIT_TUNNELING, config).contains("2"))
        assertTrue(SettingsCatalog.categorySummary(SettingsCategory.SHARED_SYSTEM_RESET, config, isIgnoringBatteryOptimizations = false).contains("Restricted"))
        assertNull(SettingsCategory.fromId("unknown_id"))
        assertNotNull(SettingsCategory.fromId(SettingsCategory.HOST_PORTS_BINDING.id))
    }

    @Test
    fun navDestinationsForRole_exposesSettingsInBothHostAndClientModes() {
        val hostRoutes = navDestinationsForRole(isClientMode = false).map { it.route }
        assertEquals(listOf("gateway", "clients", "dns_traffic", "config", "guide"), hostRoutes)

        val clientRoutes = navDestinationsForRole(isClientMode = true).map { it.route }
        assertEquals(listOf("gateway", "config", "guide"), clientRoutes)
    }
}
