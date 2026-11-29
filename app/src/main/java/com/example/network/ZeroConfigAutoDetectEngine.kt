package com.example.network

import com.example.model.GatewayConfig
import com.example.model.HotspotSourceType
import com.example.model.HotspotTopologySnapshot
import com.example.model.InterfaceKind
import com.example.model.NetworkInterfaceInfo
import com.example.model.VpnProtectionState
import com.example.model.VpnStatusInfo
import com.example.model.WifiDirectHotspotState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Event-driven Non-Root Zero-Config Auto-Detect Coordinator.
 *
 * Correlates live OS network callbacks, Wi-Fi Direct Group Owner state, Gateway service status,
 * and active discovery broadcasters into a single [HotspotTopologySnapshot].
 *
 * Implements the Fail-Open VPN Watchdog ("Warn & Keep Sharing"):
 * - When the host phone's external VPN disconnects while RelayGate is running and Kill Switch is OFF,
 *   transitions immediately to [VpnProtectionState.FALLBACK_UNPROTECTED], records an audit event,
 *   and allows hotspot clients to continue over the host's normal uplink with a live UI/notification warning.
 * - When the external VPN reconnects, restores [VpnProtectionState.PROTECTED] automatically and logs recovery.
 */
object ZeroConfigAutoDetectEngine {

    private val _state = MutableStateFlow(HotspotTopologySnapshot())
    val state: StateFlow<HotspotTopologySnapshot> = _state.asStateFlow()

    @Volatile
    private var wpadMdnsLive: Boolean = false

    @Volatile
    private var udpBeaconLive: Boolean = false

    @Volatile
    private var pacEndpointLive: Boolean = false

    @Volatile
    private var lastObservedVpnProtectedWhileRunning: Boolean = false

    @Volatile
    private var lastAuditProtectionState: VpnProtectionState? = null

    fun updateDiscoveryHealth(
        wpadMdnsActive: Boolean,
        udpBeaconActive: Boolean,
        pacEndpointActive: Boolean
    ) {
        wpadMdnsLive = wpadMdnsActive
        udpBeaconLive = udpBeaconActive
        pacEndpointLive = pacEndpointActive
        val prev = _state.value
        if (prev.wpadMdnsActive != wpadMdnsActive ||
            prev.udpBeaconActive != udpBeaconActive ||
            prev.pacEndpointActive != pacEndpointActive
        ) {
            _state.value = prev.copy(
                wpadMdnsActive = wpadMdnsActive,
                udpBeaconActive = udpBeaconActive,
                pacEndpointActive = pacEndpointActive,
                lastUpdatedMillis = System.currentTimeMillis()
            )
        }
    }

    fun classifyHotspotSource(
        interfaces: List<NetworkInterfaceInfo>,
        wifiDirectState: WifiDirectHotspotState
    ): Pair<HotspotSourceType, NetworkInterfaceInfo?> {
        if (wifiDirectState.isActive) {
            val p2pIface = interfaces.firstOrNull {
                it.name.lowercase().startsWith("p2p") || it.ipAddress == wifiDirectState.groupOwnerIp
            } ?: NetworkInterfaceInfo(
                name = "p2p0",
                ipAddress = wifiDirectState.groupOwnerIp,
                kind = InterfaceKind.HOTSPOT
            )
            return HotspotSourceType.WIFI_DIRECT_AP to p2pIface
        }

        val p2pDetected = interfaces.firstOrNull {
            it.kind == InterfaceKind.HOTSPOT &&
                (it.name.lowercase().startsWith("p2p") || it.ipAddress.startsWith("192.168.49."))
        }
        if (p2pDetected != null) {
            return HotspotSourceType.WIFI_DIRECT_AP to p2pDetected
        }

        val systemHotspot = interfaces.firstOrNull { it.kind == InterfaceKind.HOTSPOT }
        if (systemHotspot != null) {
            return HotspotSourceType.SYSTEM_HOTSPOT to systemHotspot
        }

        val usbTether = interfaces.firstOrNull { it.kind == InterfaceKind.USB_TETHER }
        if (usbTether != null) {
            return HotspotSourceType.USB_TETHER to usbTether
        }

        val wifiLan = interfaces.firstOrNull { it.kind == InterfaceKind.WIFI }
        if (wifiLan != null) {
            return HotspotSourceType.WIFI_LAN_ONLY to wifiLan
        }

        return HotspotSourceType.NONE to null
    }

    fun computeProtectionState(
        gatewayRunning: Boolean,
        vpnActive: Boolean,
        killSwitchEnabled: Boolean
    ): VpnProtectionState {
        return when {
            vpnActive -> VpnProtectionState.PROTECTED
            !gatewayRunning -> VpnProtectionState.IDLE_NO_VPN
            killSwitchEnabled -> VpnProtectionState.KILL_SWITCH_BLOCKING
            else -> VpnProtectionState.FALLBACK_UNPROTECTED
        }
    }

    fun updateSnapshot(
        gatewayRunning: Boolean,
        config: GatewayConfig,
        vpnStatus: VpnStatusInfo,
        interfaces: List<NetworkInterfaceInfo>,
        wifiDirectState: WifiDirectHotspotState,
        resolvedLanIp: String,
        recordAuditTransitions: Boolean = true
    ): HotspotTopologySnapshot {
        val prev = _state.value
        val now = System.currentTimeMillis()
        val (sourceType, detectedIface) = classifyHotspotSource(interfaces, wifiDirectState)
        val effectiveVpnActive = vpnStatus.isVpnActive || config.hasUpstreamVpnProxyConfigured
        val effectiveVpnLabel = vpnStatus.vpnInterfaceName ?: if (config.hasUpstreamVpnProxyConfigured) {
            "VPN Proxy (${config.upstreamVpnHost})"
        } else {
            null
        }
        val nextProtection = computeProtectionState(
            gatewayRunning = gatewayRunning,
            vpnActive = effectiveVpnActive,
            killSwitchEnabled = config.requireVpnKillSwitch
        )

        val effectiveIp = when {
            config.bindAddress.isNotBlank() && config.bindAddress != "0.0.0.0" -> config.bindAddress
            wifiDirectState.isActive -> wifiDirectState.groupOwnerIp
            detectedIface != null -> detectedIface.ipAddress
            else -> resolvedLanIp
        }

        var dropCount = prev.vpnDropCount
        var dropTimestamp = prev.vpnDropTimestampMillis

        if (gatewayRunning) {
            val droppedNow = lastObservedVpnProtectedWhileRunning && !effectiveVpnActive
            val recoveredNow = !lastObservedVpnProtectedWhileRunning &&
                effectiveVpnActive &&
                lastAuditProtectionState == VpnProtectionState.FALLBACK_UNPROTECTED

            if (droppedNow) {
                dropCount += 1
                dropTimestamp = now
                if (recordAuditTransitions) {
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "VPN Disconnected",
                        detail = if (config.requireVpnKillSwitch) {
                            "Kill Switch blocking hotspot traffic until external VPN reconnects"
                        } else {
                            "Fail-Open warning: hotspot traffic continuing over normal ${vpnStatus.upstreamTransport} uplink"
                        }
                    )
                }
            } else if (recoveredNow) {
                dropTimestamp = null
                if (recordAuditTransitions) {
                    GatewayTelemetryStore.recordPolicyAuditEvent(
                        target = "VPN Reconnected",
                        detail = "Restored VPN protection on ${effectiveVpnLabel ?: "tun0"} — outbound routing active"
                    )
                }
            } else if (nextProtection == VpnProtectionState.FALLBACK_UNPROTECTED && dropTimestamp == null) {
                dropTimestamp = now
            } else if (effectiveVpnActive) {
                dropTimestamp = null
            }

            lastObservedVpnProtectedWhileRunning = effectiveVpnActive
            lastAuditProtectionState = nextProtection
        } else {
            lastObservedVpnProtectedWhileRunning = false
            lastAuditProtectionState = null
            dropTimestamp = null
        }

        val snapshot = HotspotTopologySnapshot(
            vpnProtectionState = nextProtection,
            activeHotspotSource = sourceType,
            hotspotInterfaceName = detectedIface?.name,
            resolvedGatewayIp = effectiveIp,
            vpnInterfaceName = effectiveVpnLabel,
            upstreamTransport = vpnStatus.upstreamTransport,
            wpadMdnsActive = gatewayRunning && wpadMdnsLive,
            udpBeaconActive = gatewayRunning && udpBeaconLive,
            pacEndpointActive = gatewayRunning && config.zeroConfigEnabled && config.httpEnabled && pacEndpointLive,
            vpnDropTimestampMillis = dropTimestamp,
            vpnDropCount = dropCount,
            lastUpdatedMillis = now
        )
        val unchanged = prev.vpnProtectionState == snapshot.vpnProtectionState &&
            prev.activeHotspotSource == snapshot.activeHotspotSource &&
            prev.hotspotInterfaceName == snapshot.hotspotInterfaceName &&
            prev.resolvedGatewayIp == snapshot.resolvedGatewayIp &&
            prev.vpnInterfaceName == snapshot.vpnInterfaceName &&
            prev.upstreamTransport == snapshot.upstreamTransport &&
            prev.wpadMdnsActive == snapshot.wpadMdnsActive &&
            prev.udpBeaconActive == snapshot.udpBeaconActive &&
            prev.pacEndpointActive == snapshot.pacEndpointActive &&
            prev.vpnDropTimestampMillis == snapshot.vpnDropTimestampMillis &&
            prev.vpnDropCount == snapshot.vpnDropCount

        if (unchanged) {
            return prev
        }
        _state.value = snapshot
        return snapshot
    }

    fun resetForTest() {
        wpadMdnsLive = false
        udpBeaconLive = false
        pacEndpointLive = false
        lastObservedVpnProtectedWhileRunning = false
        lastAuditProtectionState = null
        _state.value = HotspotTopologySnapshot()
    }
}
