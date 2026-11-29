package com.example

import com.example.model.DiagnosticFixAction
import com.example.model.DiagnosticOverallVerdict
import com.example.model.DiagnosticStageId
import com.example.model.DiagnosticStageResult
import com.example.model.DiagnosticStageStatus
import com.example.model.GatewayConfig
import com.example.model.GatewayStatus
import com.example.model.GatewayTelemetry
import com.example.model.HotspotSourceType
import com.example.model.HotspotTopologySnapshot
import com.example.model.InterfaceKind
import com.example.model.NetworkInterfaceInfo
import com.example.model.VpnProtectionState
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import com.example.model.WifiDirectHotspotStatus
import com.example.network.DohResolver
import com.example.network.HttpHttpsProxyServer
import com.example.network.ZeroConfigAutoDetectEngine
import com.example.network.ZeroConfigDiagnosticsRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket

class ZeroConfigAutoDetectAndDiagnosticsUnitTest {

    @Before
    fun setUp() {
        ZeroConfigAutoDetectEngine.resetForTest()
    }

    @After
    fun tearDown() {
        ZeroConfigAutoDetectEngine.resetForTest()
    }

    private fun allocateFreeLoopbackPort(): Int = ServerSocket().use { sock ->
        sock.reuseAddress = false
        sock.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        sock.localPort
    }

    @Test
    fun autoDetectEngine_tracksFailOpenVpnDropAndAutomaticRecovery() {
        val baseConfig = GatewayConfig(
            bindOutboundToVpn = true,
            requireVpnKillSwitch = false
        )
        val hotspotIfaces = listOf(
            NetworkInterfaceInfo(name = "ap0", ipAddress = "192.168.43.1", kind = InterfaceKind.HOTSPOT)
        )
        val wifiDirectOff = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)

        // 1. VPN active while Gateway is running -> PROTECTED
        val protectedSnap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = true,
            config = baseConfig,
            vpnStatus = VpnStatusInfo(isVpnActive = true, vpnInterfaceName = "tun0", upstreamTransport = "Cellular"),
            interfaces = hotspotIfaces,
            wifiDirectState = wifiDirectOff,
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.PROTECTED, protectedSnap.vpnProtectionState)
        assertEquals(HotspotSourceType.SYSTEM_HOTSPOT, protectedSnap.activeHotspotSource)
        assertEquals("ap0", protectedSnap.hotspotInterfaceName)
        assertEquals("192.168.43.1", protectedSnap.resolvedGatewayIp)
        assertEquals(0, protectedSnap.vpnDropCount)
        assertNull(protectedSnap.vpnDropTimestampMillis)

        // 2. VPN drops mid-session with Kill Switch OFF -> FALLBACK_UNPROTECTED (Fail-Open)
        val droppedSnap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = true,
            config = baseConfig,
            vpnStatus = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Cellular"),
            interfaces = hotspotIfaces,
            wifiDirectState = wifiDirectOff,
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.FALLBACK_UNPROTECTED, droppedSnap.vpnProtectionState)
        assertEquals(1, droppedSnap.vpnDropCount)
        assertNotNull(droppedSnap.vpnDropTimestampMillis)

        // 3. VPN reconnects -> automatically returns to PROTECTED and clears drop timestamp
        val recoveredSnap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = true,
            config = baseConfig,
            vpnStatus = VpnStatusInfo(isVpnActive = true, vpnInterfaceName = "tun0", upstreamTransport = "Cellular"),
            interfaces = hotspotIfaces,
            wifiDirectState = wifiDirectOff,
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.PROTECTED, recoveredSnap.vpnProtectionState)
        assertEquals(1, recoveredSnap.vpnDropCount)
        assertNull(recoveredSnap.vpnDropTimestampMillis)

        // 4. VPN drops again with Kill Switch ON -> KILL_SWITCH_BLOCKING
        val killSwitchSnap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = true,
            config = baseConfig.copy(requireVpnKillSwitch = true),
            vpnStatus = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Cellular"),
            interfaces = hotspotIfaces,
            wifiDirectState = wifiDirectOff,
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.KILL_SWITCH_BLOCKING, killSwitchSnap.vpnProtectionState)
        assertEquals(2, killSwitchSnap.vpnDropCount)

        // 5. Gateway stopped with no VPN -> IDLE_NO_VPN
        val idleSnap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = false,
            config = baseConfig,
            vpnStatus = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Cellular"),
            interfaces = hotspotIfaces,
            wifiDirectState = wifiDirectOff,
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.IDLE_NO_VPN, idleSnap.vpnProtectionState)
        assertNull(idleSnap.vpnDropTimestampMillis)
    }

    @Test
    fun autoDetectEngine_classifiesHotspotSourcesByPriority() {
        val apIface = NetworkInterfaceInfo("ap0", "192.168.43.1", InterfaceKind.HOTSPOT)
        val p2pIface = NetworkInterfaceInfo("p2p-wlan0-0", "192.168.49.1", InterfaceKind.HOTSPOT)
        val usbIface = NetworkInterfaceInfo("rndis0", "192.168.42.129", InterfaceKind.USB_TETHER)
        val wifiIface = NetworkInterfaceInfo("wlan0", "192.168.1.44", InterfaceKind.WIFI)

        // Active Wi-Fi Direct manager takes top priority
        val (wdType, wdIface) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = listOf(wifiIface, apIface),
            wifiDirectState = WifiDirectHotspotState(
                status = WifiDirectHotspotStatus.ACTIVE,
                ssid = "DIRECT-RG-RelayGate",
                groupOwnerIp = "192.168.49.1"
            )
        )
        assertEquals(HotspotSourceType.WIFI_DIRECT_AP, wdType)
        assertEquals("192.168.49.1", wdIface?.ipAddress)

        // Detected p2p interface even when manager state is idle
        val (p2pType, _) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = listOf(wifiIface, p2pIface),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        )
        assertEquals(HotspotSourceType.WIFI_DIRECT_AP, p2pType)

        // System Hotspot beats USB & Wi-Fi LAN
        val (sysType, _) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = listOf(wifiIface, usbIface, apIface),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        )
        assertEquals(HotspotSourceType.SYSTEM_HOTSPOT, sysType)

        // USB tether beats Wi-Fi LAN
        val (usbType, _) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = listOf(wifiIface, usbIface),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        )
        assertEquals(HotspotSourceType.USB_TETHER, usbType)

        // Wi-Fi LAN fallback
        val (lanType, _) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = listOf(wifiIface),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        )
        assertEquals(HotspotSourceType.WIFI_LAN_ONLY, lanType)

        // No interfaces
        val (noneType, noneIface) = ZeroConfigAutoDetectEngine.classifyHotspotSource(
            interfaces = emptyList(),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        )
        assertEquals(HotspotSourceType.NONE, noneType)
        assertNull(noneIface)
    }

    @Test
    fun diagnosticsRunner_evaluatesVpnHotspotAndVerdictRulesCorrectly() = runBlocking {
        val activeVpn = VpnStatusInfo(isVpnActive = true, vpnInterfaceName = "tun0", upstreamTransport = "Wi-Fi")
        val noVpn = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Cellular")

        val passVpn = ZeroConfigDiagnosticsRunner.evaluateVpnStage(
            GatewayConfig(bindOutboundToVpn = true, requireVpnKillSwitch = false),
            activeVpn
        )
        assertEquals(DiagnosticStageStatus.PASS, passVpn.status)
        assertNull(passVpn.fixAction)

        val unpinnedVpn = ZeroConfigDiagnosticsRunner.evaluateVpnStage(
            GatewayConfig(bindOutboundToVpn = false, requireVpnKillSwitch = false),
            activeVpn
        )
        assertEquals(DiagnosticStageStatus.WARN, unpinnedVpn.status)
        assertEquals(DiagnosticFixAction.ENABLE_VPN_PINNING, unpinnedVpn.fixAction)

        val failOpenVpn = ZeroConfigDiagnosticsRunner.evaluateVpnStage(
            GatewayConfig(bindOutboundToVpn = true, requireVpnKillSwitch = false),
            noVpn
        )
        assertEquals(DiagnosticStageStatus.WARN, failOpenVpn.status)
        assertEquals(DiagnosticFixAction.RECHECK_VPN, failOpenVpn.fixAction)

        val blockedVpn = ZeroConfigDiagnosticsRunner.evaluateVpnStage(
            GatewayConfig(bindOutboundToVpn = true, requireVpnKillSwitch = true),
            noVpn
        )
        assertEquals(DiagnosticStageStatus.FAIL, blockedVpn.status)
        assertEquals(DiagnosticFixAction.DISABLE_KILL_SWITCH, blockedVpn.fixAction)

        // Hotspot stage evaluations
        val wifiLanWarn = ZeroConfigDiagnosticsRunner.evaluateHotspotStage(
            HotspotTopologySnapshot(activeHotspotSource = HotspotSourceType.WIFI_LAN_ONLY, resolvedGatewayIp = "192.168.1.20")
        )
        assertEquals(DiagnosticStageStatus.WARN, wifiLanWarn.status)
        assertEquals(DiagnosticFixAction.START_WIFI_DIRECT, wifiLanWarn.fixAction)

        val noHotspotFail = ZeroConfigDiagnosticsRunner.evaluateHotspotStage(
            HotspotTopologySnapshot(activeHotspotSource = HotspotSourceType.NONE)
        )
        assertEquals(DiagnosticStageStatus.FAIL, noHotspotFail.status)
        assertEquals(DiagnosticFixAction.START_WIFI_DIRECT, noHotspotFail.fixAction)

        // Overall verdict checks
        val allPassExceptWaitingClients = listOf(
            DiagnosticStageResult(stageId = DiagnosticStageId.VPN_TUNNEL, status = DiagnosticStageStatus.PASS, summary = "OK"),
            DiagnosticStageResult(stageId = DiagnosticStageId.HOTSPOT_AP, status = DiagnosticStageStatus.PASS, summary = "OK"),
            DiagnosticStageResult(stageId = DiagnosticStageId.LOCAL_PROXY, status = DiagnosticStageStatus.PASS, summary = "OK"),
            DiagnosticStageResult(stageId = DiagnosticStageId.DISCOVERY_STACK, status = DiagnosticStageStatus.PASS, summary = "OK"),
            DiagnosticStageResult(stageId = DiagnosticStageId.PROXIED_EGRESS, status = DiagnosticStageStatus.PASS, summary = "OK"),
            DiagnosticStageResult(stageId = DiagnosticStageId.CLIENT_TRAFFIC, status = DiagnosticStageStatus.WARN, summary = "Waiting for guest")
        )
        assertEquals(
            DiagnosticOverallVerdict.READY,
            ZeroConfigDiagnosticsRunner.computeOverallVerdict(allPassExceptWaitingClients, vpnActive = true)
        )
        assertEquals(
            DiagnosticOverallVerdict.WARNING_UNPROTECTED,
            ZeroConfigDiagnosticsRunner.computeOverallVerdict(
                allPassExceptWaitingClients.map {
                    if (it.stageId == DiagnosticStageId.VPN_TUNNEL) it.copy(status = DiagnosticStageStatus.WARN) else it
                },
                vpnActive = false
            )
        )
    }

    @Test
    fun diagnosticsRunner_verifiesLiveLocalProxyAndPacDiscoveryOnLoopback() = runBlocking {
        val port = allocateFreeLoopbackPort()
        val cfg = GatewayConfig(
            bindAddress = "127.0.0.1",
            httpEnabled = true,
            httpPort = port,
            socksEnabled = false,
            dnsEnabled = false,
            wpadMdnsEnabled = true,
            bindOutboundToVpn = true,
            requireVpnKillSwitch = false
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val doh = DohResolver()
        val server = HttpHttpsProxyServer(
            dohResolver = doh,
            configProvider = { cfg },
            preferredLanIpProvider = { "192.168.49.1" },
            isVpnAllowed = { true },
            isVpnActiveProvider = { false }
        )
        try {
            val boundPort = server.startOnLoopback(scope, preferredPort = port, allowEphemeralFallback = false)
            delay(60)

            val topology = HotspotTopologySnapshot(
                vpnProtectionState = VpnProtectionState.FALLBACK_UNPROTECTED,
                activeHotspotSource = HotspotSourceType.WIFI_DIRECT_AP,
                hotspotInterfaceName = "p2p0",
                resolvedGatewayIp = "192.168.49.1",
                wpadMdnsActive = true,
                udpBeaconActive = true,
                pacEndpointActive = true
            )
            val result = ZeroConfigDiagnosticsRunner.runFullSuite(
                config = cfg.copy(httpPort = boundPort),
                telemetry = GatewayTelemetry(status = GatewayStatus.RUNNING),
                vpnStatus = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Wi-Fi"),
                topology = topology,
                dohResolver = doh
            )

            assertEquals(6, result.stages.size)
            assertNotNull(result.completedAtMillis)

            val stageMap = result.stages.associateBy { it.stageId }
            assertEquals(DiagnosticStageStatus.WARN, stageMap.getValue(DiagnosticStageId.VPN_TUNNEL).status)
            assertEquals(DiagnosticFixAction.RECHECK_VPN, stageMap.getValue(DiagnosticStageId.VPN_TUNNEL).fixAction)
            assertEquals(DiagnosticStageStatus.PASS, stageMap.getValue(DiagnosticStageId.HOTSPOT_AP).status)
            assertEquals(DiagnosticStageStatus.PASS, stageMap.getValue(DiagnosticStageId.LOCAL_PROXY).status)
            assertEquals(DiagnosticStageStatus.PASS, stageMap.getValue(DiagnosticStageId.DISCOVERY_STACK).status)
            assertTrue(
                stageMap.getValue(DiagnosticStageId.DISCOVERY_STACK).summary.contains("192.168.49.1:$boundPort")
            )
            assertEquals(DiagnosticStageStatus.WARN, stageMap.getValue(DiagnosticStageId.CLIENT_TRAFFIC).status)
        } finally {
            server.stop()
            doh.close()
            scope.cancel()
        }
    }

    @Test
    fun upstreamVpnProxyChaining_recognizedByAutoDetectAndDiagnosticsRunner() = runBlocking {
        val mockSocksServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val socksPort = mockSocksServer.localPort
        val socksThread = Thread {
            runCatching {
                mockSocksServer.use { ss ->
                    ss.accept().use { c ->
                        val greeting = ByteArray(3)
                        c.getInputStream().read(greeting)
                        c.getOutputStream().write(byteArrayOf(0x05, 0x00))
                        c.getOutputStream().flush()
                    }
                }
            }
        }
        socksThread.start()

        val chainingCfg = GatewayConfig(
            upstreamVpnProxyEnabled = true,
            upstreamVpnHost = "127.0.0.1",
            upstreamVpnSocksPort = socksPort,
            requireVpnKillSwitch = true
        )
        val noOsVpn = VpnStatusInfo(isVpnActive = false, vpnInterfaceName = null, upstreamTransport = "Wi-Fi")

        // Auto-Detect recognizes upstream VPN proxy chaining as PROTECTED even without OS tun0
        val snap = ZeroConfigAutoDetectEngine.updateSnapshot(
            gatewayRunning = true,
            config = chainingCfg,
            vpnStatus = noOsVpn,
            interfaces = listOf(NetworkInterfaceInfo("ap0", "192.168.43.1", InterfaceKind.HOTSPOT)),
            wifiDirectState = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF),
            resolvedLanIp = "192.168.43.1",
            recordAuditTransitions = false
        )
        assertEquals(VpnProtectionState.PROTECTED, snap.vpnProtectionState)
        assertTrue(snap.vpnInterfaceName.orEmpty().contains("127.0.0.1"))

        // Live upstream SOCKS5 port -> PASS
        val liveStage = ZeroConfigDiagnosticsRunner.evaluateVpnStage(chainingCfg, noOsVpn)
        socksThread.join(2_000)
        assertEquals(DiagnosticStageStatus.PASS, liveStage.status)

        // Closed upstream SOCKS5 port -> FAIL
        val closedPort = allocateFreeLoopbackPort()
        val deadStage = ZeroConfigDiagnosticsRunner.evaluateVpnStage(
            chainingCfg.copy(upstreamVpnSocksPort = closedPort),
            noOsVpn
        )
        assertEquals(DiagnosticStageStatus.FAIL, deadStage.status)
    }
}
