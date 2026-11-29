package com.example

import android.content.Intent
import com.example.model.AutoDetectEngineStatus
import com.example.model.DetectedTetheringInterface
import com.example.model.DetectedVpnInterface
import com.example.model.GatewayConfig
import com.example.model.HotspotSourceType
import com.example.model.TetheringChannelType
import com.example.model.VpnDetectionSource
import com.example.model.VpnProtectionState
import com.example.model.WifiDirectHotspotState
import com.example.model.WifiDirectHotspotStatus
import com.example.model.WifiHotspotApState
import com.example.network.AutoDetectInterfaceScanner
import com.example.network.ZeroConfigAutoDetectEngine
import com.example.service.AutoDetectEngineService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AutoDetectEngineServiceUnitTest {

    @Before
    fun setUp() {
        AutoDetectEngineService.resetStateForTest()
        ZeroConfigAutoDetectEngine.resetForTest()
    }

    @After
    fun tearDown() {
        AutoDetectEngineService.resetStateForTest()
        ZeroConfigAutoDetectEngine.resetForTest()
    }

    @Test
    fun scanner_identifiesVpnInterfaceNamesAndRejectsStandardLocalInterfaces() {
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("tun0"))
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("wg0"))
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("wireguard1"))
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("ppp0"))
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("ipsec0"))
        assertTrue(AutoDetectInterfaceScanner.isVpnInterfaceName("tailscale0"))

        assertFalse(AutoDetectInterfaceScanner.isVpnInterfaceName("wlan0"))
        assertFalse(AutoDetectInterfaceScanner.isVpnInterfaceName("ap0"))
        assertFalse(AutoDetectInterfaceScanner.isVpnInterfaceName("rmnet_data0"))
        assertFalse(AutoDetectInterfaceScanner.isVpnInterfaceName(""))
    }

    @Test
    fun scanner_mapsAndroidWifiApStateCodesAccurately() {
        assertEquals(WifiHotspotApState.DISABLING, AutoDetectInterfaceScanner.parseWifiApStateCode(10))
        assertEquals(WifiHotspotApState.DISABLED, AutoDetectInterfaceScanner.parseWifiApStateCode(11))
        assertEquals(WifiHotspotApState.ENABLING, AutoDetectInterfaceScanner.parseWifiApStateCode(12))
        assertEquals(WifiHotspotApState.ENABLED, AutoDetectInterfaceScanner.parseWifiApStateCode(13))
        assertEquals(WifiHotspotApState.FAILED, AutoDetectInterfaceScanner.parseWifiApStateCode(14))
        assertEquals(WifiHotspotApState.UNKNOWN, AutoDetectInterfaceScanner.parseWifiApStateCode(99))
    }

    @Test
    fun scanner_classifiesAllLocalTetheringChannelsCorrectly() {
        assertEquals(
            TetheringChannelType.WIFI_DIRECT_AP,
            AutoDetectInterfaceScanner.classifyTetheringChannel("p2p-wlan0-0", "192.168.49.1")
        )
        assertEquals(
            TetheringChannelType.WIFI_HOTSPOT,
            AutoDetectInterfaceScanner.classifyTetheringChannel("ap0", "192.168.43.1")
        )
        assertEquals(
            TetheringChannelType.WIFI_HOTSPOT,
            AutoDetectInterfaceScanner.classifyTetheringChannel(
                interfaceName = "wlan1",
                ipAddress = "192.168.187.1",
                upstreamWifiInterfaceLower = "wlan0"
            )
        )
        assertEquals(
            TetheringChannelType.WIFI_HOTSPOT,
            AutoDetectInterfaceScanner.classifyTetheringChannel(
                interfaceName = "wlan0",
                ipAddress = "192.168.210.1",
                upstreamWifiInterfaceLower = "wlan0",
                tetheredInterfacesLower = setOf("wlan0")
            )
        )
        assertEquals(
            TetheringChannelType.USB_TETHER,
            AutoDetectInterfaceScanner.classifyTetheringChannel("rndis0", "192.168.42.129")
        )
        assertEquals(
            TetheringChannelType.BLUETOOTH_TETHER,
            AutoDetectInterfaceScanner.classifyTetheringChannel("bt-pan", "192.168.44.1")
        )
        assertEquals(
            TetheringChannelType.ETHERNET_TETHER,
            AutoDetectInterfaceScanner.classifyTetheringChannel("eth0", "192.168.100.1")
        )
        assertEquals(
            TetheringChannelType.WIFI_LAN,
            AutoDetectInterfaceScanner.classifyTetheringChannel(
                interfaceName = "wlan0",
                ipAddress = "192.168.1.42",
                upstreamWifiInterfaceLower = "wlan0"
            )
        )
    }

    @Test
    fun scanner_evaluateScanSnapshot_correlatesVpnAndTetheringAndSyncsTopology() {
        val vpn = DetectedVpnInterface(
            interfaceName = "tun0",
            addresses = listOf("10.8.0.2"),
            dnsServers = listOf("1.1.1.1"),
            mtu = 1420,
            source = VpnDetectionSource.CONNECTIVITY_MANAGER,
            isValidatedInternet = true,
            underlyingTransports = listOf("Cellular")
        )
        val hotspot = DetectedTetheringInterface(
            interfaceName = "ap0",
            ipAddress = "192.168.43.1",
            prefixLength = 24,
            channelType = TetheringChannelType.WIFI_HOTSPOT,
            isTetherBroadcastConfirmed = true
        )
        val wifiLan = DetectedTetheringInterface(
            interfaceName = "wlan0",
            ipAddress = "192.168.1.15",
            prefixLength = 24,
            channelType = TetheringChannelType.WIFI_LAN
        )

        // 1. Active VPN + Active Hotspot -> Zero-Config Ready & VPN Protected
        val ready = AutoDetectInterfaceScanner.evaluateScanSnapshot(
            activeVpnInterfaces = listOf(vpn),
            activeTetheringInterfaces = listOf(wifiLan, hotspot),
            underlyingTransports = listOf("Cellular"),
            hasInternet = true,
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            wifiApState = WifiHotspotApState.ENABLED,
            broadcastTetheredInterfaces = setOf("ap0"),
            gatewayRunning = true,
            config = GatewayConfig(requireVpnKillSwitch = false),
            scanCount = 1L,
            triggerReason = "unit_test"
        )
        assertEquals(AutoDetectEngineStatus.ACTIVE, ready.engineStatus)
        assertTrue(ready.isVpnActive)
        assertTrue(ready.isTetheringActive)
        assertTrue(ready.isZeroConfigReady)
        assertEquals("tun0", ready.primaryVpnInterface?.interfaceName)
        assertEquals(TetheringChannelType.WIFI_HOTSPOT, ready.primaryTetheringChannel)
        assertEquals("192.168.43.1", ready.primaryTetheringInterface?.ipAddress)
        assertEquals(VpnProtectionState.PROTECTED, ready.topologySnapshot.vpnProtectionState)
        assertEquals(HotspotSourceType.SYSTEM_HOTSPOT, ready.topologySnapshot.activeHotspotSource)
        assertEquals("192.168.43.1", ZeroConfigAutoDetectEngine.state.value.resolvedGatewayIp)

        // 2. VPN drops with Kill Switch OFF -> Fail-Open keeps Zero-Config ready with warning
        val failOpen = AutoDetectInterfaceScanner.evaluateScanSnapshot(
            activeVpnInterfaces = emptyList(),
            activeTetheringInterfaces = listOf(hotspot),
            underlyingTransports = listOf("Cellular"),
            hasInternet = true,
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            wifiApState = WifiHotspotApState.ENABLED,
            broadcastTetheredInterfaces = setOf("ap0"),
            gatewayRunning = true,
            config = GatewayConfig(requireVpnKillSwitch = false),
            scanCount = 2L,
            triggerReason = "vpn_lost"
        )
        assertFalse(failOpen.isVpnActive)
        assertTrue(failOpen.isTetheringActive)
        assertTrue(failOpen.isZeroConfigReady)
        assertEquals(VpnProtectionState.FALLBACK_UNPROTECTED, failOpen.topologySnapshot.vpnProtectionState)
        assertTrue(failOpen.readinessSummary.contains("Fail-Open"))

        // 3. VPN drops with Kill Switch ON -> Zero-Config blocked
        val blocked = AutoDetectInterfaceScanner.evaluateScanSnapshot(
            activeVpnInterfaces = emptyList(),
            activeTetheringInterfaces = listOf(hotspot),
            underlyingTransports = listOf("Cellular"),
            hasInternet = true,
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            wifiApState = WifiHotspotApState.ENABLED,
            broadcastTetheredInterfaces = setOf("ap0"),
            gatewayRunning = true,
            config = GatewayConfig(requireVpnKillSwitch = true),
            scanCount = 3L,
            triggerReason = "kill_switch_check"
        )
        assertFalse(blocked.isZeroConfigReady)
        assertEquals(VpnProtectionState.KILL_SWITCH_BLOCKING, blocked.topologySnapshot.vpnProtectionState)
    }

    @Test
    fun autoDetectEngineService_startsScansBindsAndStopsCleanly() = runBlocking {
        val controller = Robolectric.buildService(AutoDetectEngineService::class.java)
        val service = controller.create().get()

        val startIntent = Intent(AutoDetectEngineService.ACTION_START_ENGINE).apply {
            putExtra(AutoDetectEngineService.EXTRA_TRIGGER_REASON, "test_start")
        }
        service.onStartCommand(startIntent, 0, 1)

        // Wait briefly for IO coroutine scan to complete
        var waitedMs = 0
        while (AutoDetectEngineService.scanResult.value.scanCount < 1L && waitedMs < 2_000) {
            delay(40)
            waitedMs += 40
        }

        val afterStart = AutoDetectEngineService.scanResult.value
        assertEquals(AutoDetectEngineStatus.ACTIVE, afterStart.engineStatus)
        assertTrue("Expected at least 1 scan cycle", afterStart.scanCount >= 1L)
        assertTrue(afterStart.lastScanTimestampMillis > 0L)

        // Verify local Binder binding & manual binder scan trigger
        val binder = service.onBind(Intent()) as? AutoDetectEngineService.AutoDetectBinder
        assertNotNull(binder)
        assertEquals(service, binder!!.getService())
        val countBeforeBinderScan = AutoDetectEngineService.scanResult.value.scanCount
        binder.scanNow("binder_unit_test")

        waitedMs = 0
        while (AutoDetectEngineService.scanResult.value.scanCount <= countBeforeBinderScan && waitedMs < 2_000) {
            delay(40)
            waitedMs += 40
        }
        assertTrue(AutoDetectEngineService.scanResult.value.scanCount > countBeforeBinderScan)

        // Stop service cleanly
        service.onStartCommand(Intent(AutoDetectEngineService.ACTION_STOP_ENGINE), 0, 2)
        controller.destroy()
        assertEquals(AutoDetectEngineStatus.STOPPED, AutoDetectEngineService.scanResult.value.engineStatus)
    }

    @Test
    fun scanner_filtersIgnoredOsInterfacesBeforeSyscallsAndReusesOsSnapshotInCacheMode() {
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("rmnet_data0"))
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("r_rmnet_data1"))
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("dummy0"))
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("lo"))
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("ccmni0"))
        assertTrue(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("v4-rmnet0"))

        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("tun0"))
        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("wg0"))
        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("ap0"))
        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("p2p-wlan0-0"))
        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("wlan0"))
        assertFalse(AutoDetectInterfaceScanner.isIgnoredOsInterfaceName("rndis0"))

        val cachedOs = AutoDetectInterfaceScanner.OsInterfaceSnapshot(
            vpnInterfaces = listOf(
                DetectedVpnInterface(
                    interfaceName = "wg0",
                    addresses = listOf("10.66.66.2"),
                    source = VpnDetectionSource.NETWORK_INTERFACE,
                    isValidatedInternet = true
                )
            ),
            tetheringInterfaces = listOf(
                DetectedTetheringInterface(
                    interfaceName = "ap0",
                    ipAddress = "192.168.43.1",
                    prefixLength = 24,
                    channelType = TetheringChannelType.WIFI_HOTSPOT
                )
            ),
            capturedAtMillis = 123_456L
        )

        val (scan1, returnedOs1) = AutoDetectInterfaceScanner.scanFromCache(
            cachedNetworks = emptyList(),
            cachedOsSnapshot = cachedOs,
            refreshOsInterfaces = false,
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            wifiApState = WifiHotspotApState.ENABLED,
            broadcastTetheredInterfaces = setOf("ap0"),
            gatewayRunning = true,
            config = GatewayConfig(requireVpnKillSwitch = false),
            scanCount = 1L,
            triggerReason = "config_only_update"
        )
        assertEquals(123_456L, returnedOs1.capturedAtMillis)
        assertTrue(scan1.isVpnActive)
        assertEquals("wg0", scan1.primaryVpnInterface?.interfaceName)
        assertTrue(scan1.isZeroConfigReady)
        assertTrue(scan1.lastScanDurationMs >= 0L)

        val (scan2, _) = AutoDetectInterfaceScanner.scanFromCache(
            cachedNetworks = emptyList(),
            cachedOsSnapshot = cachedOs,
            refreshOsInterfaces = false,
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            wifiApState = WifiHotspotApState.ENABLED,
            broadcastTetheredInterfaces = setOf("ap0"),
            gatewayRunning = true,
            config = GatewayConfig(requireVpnKillSwitch = false),
            scanCount = 2L,
            triggerReason = "periodic_sweep"
        )
        assertTrue(AutoDetectInterfaceScanner.hasSameTopologySemantics(scan1, scan2))
    }
}
