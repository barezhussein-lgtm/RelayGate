package com.example

import android.net.VpnService
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientVpnDataSettings
import com.example.model.ClientVpnLaunchOrigin
import com.example.model.HostDiscoverySource
import com.example.network.RelayHostDiscovery
import com.example.service.ClientProxyVpnService
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class AlwaysOnLockdownUnitTest {

    @Test
    fun resolveEffectiveForSystem_normalAndAlwaysOnOnlyPreserveUserPreferences() {
        val custom = ClientVpnDataSettings(
            mtu = 1380,
            bypassLan = true,
            blockIpv6Leaks = false,
            autoReconnect = false,
            quicFastFailover = false,
            meteredDataSaver = true,
            sessionDataLimitMb = 500,
            splitTunnelMode = ClientSplitTunnelMode.EXCLUDE,
            splitTunnelPackages = setOf("com.android.chrome")
        )

        // Normal user-initiated tunnel leaves all preferences unchanged
        assertEquals(custom, custom.resolveEffectiveForSystem(isAlwaysOn = false, isLockdownEnabled = false))

        // Always-On without Lockdown enforces autoReconnect = true while keeping split tunnel, LAN bypass, and cap
        val alwaysOnEffective = custom.resolveEffectiveForSystem(isAlwaysOn = true, isLockdownEnabled = false)
        assertTrue(alwaysOnEffective.autoReconnect)
        assertTrue(alwaysOnEffective.bypassLan)
        assertFalse(alwaysOnEffective.blockIpv6Leaks)
        assertEquals(500, alwaysOnEffective.sessionDataLimitMb)
        assertEquals(ClientSplitTunnelMode.EXCLUDE, alwaysOnEffective.splitTunnelMode)
        assertEquals(setOf("com.android.chrome"), alwaysOnEffective.splitTunnelPackages)
        assertEquals(1380, alwaysOnEffective.mtu)
        assertFalse(alwaysOnEffective.quicFastFailover)
        assertTrue(alwaysOnEffective.meteredDataSaver)
    }

    @Test
    fun resolveEffectiveForSystem_lockdownEnforcesLeakProofFullTunnelNonDestructively() {
        val userPrefs = ClientVpnDataSettings(
            mtu = 1280,
            bypassLan = true,
            blockIpv6Leaks = false,
            autoReconnect = false,
            quicFastFailover = true,
            meteredDataSaver = true,
            sessionDataLimitMb = 1024,
            splitTunnelMode = ClientSplitTunnelMode.INCLUDE_ONLY,
            splitTunnelPackages = setOf("com.example.browser", "com.example.chat")
        )

        val lockdownEffective = userPrefs.resolveEffectiveForSystem(
            isAlwaysOn = true,
            isLockdownEnabled = true
        )

        // Lockdown overrides routing, leak protection, reconnect, data cap, and split tunnel
        assertFalse(lockdownEffective.bypassLan)
        assertTrue(lockdownEffective.blockIpv6Leaks)
        assertTrue(lockdownEffective.autoReconnect)
        assertEquals(0, lockdownEffective.sessionDataLimitMb)
        assertEquals(ClientSplitTunnelMode.OFF, lockdownEffective.splitTunnelMode)
        assertTrue(lockdownEffective.splitTunnelPackages.isEmpty())

        // Non-conflicting tuning preferences remain intact
        assertEquals(1280, lockdownEffective.mtu)
        assertTrue(lockdownEffective.quicFastFailover)
        assertTrue(lockdownEffective.meteredDataSaver)

        // Original user preferences object remains untouched
        assertEquals(ClientSplitTunnelMode.INCLUDE_ONLY, userPrefs.splitTunnelMode)
        assertEquals(2, userPrefs.splitTunnelPackages.size)
        assertEquals(1024, userPrefs.sessionDataLimitMb)
    }

    @Test
    fun classifyLaunchOrigin_distinguishesSystemAlwaysOnAndAppInitiatedIntents() {
        assertEquals(
            ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON,
            ClientProxyVpnService.classifyLaunchOrigin(action = null, appInitiated = false)
        )
        assertEquals(
            ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON,
            ClientProxyVpnService.classifyLaunchOrigin(action = VpnService.SERVICE_INTERFACE, appInitiated = false)
        )
        assertEquals(
            ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_CONNECT, appInitiated = false)
        )
        assertEquals(
            ClientVpnLaunchOrigin.SYSTEM_ALWAYS_ON,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_DISCONNECT, appInitiated = false)
        )

        assertEquals(
            ClientVpnLaunchOrigin.APP_CONNECT,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_CONNECT, appInitiated = true)
        )
        assertEquals(
            ClientVpnLaunchOrigin.APP_HOT_RELOAD,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_HOT_RELOAD, appInitiated = true)
        )
        assertEquals(
            ClientVpnLaunchOrigin.APP_DISCONNECT,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_DISCONNECT, appInitiated = true)
        )
        assertEquals(
            ClientVpnLaunchOrigin.APP_FLUSH_DNS,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_FLUSH_DNS_CACHE, appInitiated = true)
        )
        assertEquals(
            ClientVpnLaunchOrigin.APP_RESET_STATS,
            ClientProxyVpnService.classifyLaunchOrigin(action = ClientProxyVpnService.ACTION_RESET_STATS, appInitiated = true)
        )
    }

    @Test
    fun verifyHostStatus_invokesProtectSocketCallbackForLockdownCompatibility() = runBlocking {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val statusJson = """
                {"service":"RelayGate","status":"running","httpProxyPort":$port,"socks5Port":1080,"dnsDohPort":5353,"httpRunning":true,"socksRunning":true,"dnsRunning":true,"vpnActive":true,"dohProvider":"Cloudflare","authRequired":false}
            """.trimIndent()
            val serverThread = Thread {
                server.accept().use { client ->
                    val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${statusJson.toByteArray(StandardCharsets.UTF_8).size}\r\nConnection: close\r\n\r\n$statusJson"
                    client.getOutputStream().write(resp.toByteArray(StandardCharsets.UTF_8))
                    client.getOutputStream().flush()
                }
            }.apply { start() }

            val protectCalls = AtomicInteger(0)
            val verified = RelayHostDiscovery.verifyHostStatus(
                hostIp = "127.0.0.1",
                httpPort = port,
                fallbackSocksPort = 1080,
                fallbackDnsPort = 5353,
                source = HostDiscoverySource.MANUAL,
                allowLoopback = true,
                protectSocket = {
                    protectCalls.incrementAndGet()
                    true
                }
            )
            serverThread.join(1500)

            assertNotNull(verified)
            assertEquals(1, protectCalls.get())
            assertEquals(port, verified?.httpPort)
            assertTrue(verified?.vpnActive == true)
        }
    }

    @Test
    fun computeAlwaysOnBackoffMs_scalesProgressivelyOnWifiAndIdlesAt30sWithoutLan() {
        assertEquals(30_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 1, hasWifiOrLan = false))
        assertEquals(30_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 15, hasWifiOrLan = false))

        assertEquals(2_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 1, hasWifiOrLan = true))
        assertEquals(2_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 2, hasWifiOrLan = true))
        assertEquals(3_500L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 5, hasWifiOrLan = true))
        assertEquals(7_500L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 10, hasWifiOrLan = true))
        assertEquals(15_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 20, hasWifiOrLan = true))
        assertEquals(25_000L, ClientProxyVpnService.computeAlwaysOnBackoffMs(attempt = 25, hasWifiOrLan = true))
    }
}
