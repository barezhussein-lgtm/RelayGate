package com.example.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.model.WifiDirectHotspotState
import com.example.model.WifiDirectHotspotStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom

/**
 * Manages RelayGate's built-in non-root Wi-Fi Direct Hotspot Access Point (`WifiP2pManager.createGroup`).
 *
 * Creating a Wi-Fi Direct Group Owner spawns a standard WPA2 Wi-Fi network (`DIRECT-RG-...`) at the
 * deterministic gateway IP `192.168.49.1` without root privileges, without triggering carrier hotspot
 * tethering blocks, and without disturbing the Host phone's active external VPN app.
 */
object WifiDirectHotspotManager {

    const val DEFAULT_GROUP_OWNER_IP = "192.168.49.1"

    private const val PASSPHRASE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    private val secureRandom = SecureRandom()

    private val _state = MutableStateFlow(WifiDirectHotspotState())
    val state: StateFlow<WifiDirectHotspotState> = _state.asStateFlow()

    @Volatile
    private var p2pManager: WifiP2pManager? = null

    @Volatile
    private var p2pChannel: WifiP2pManager.Channel? = null

    @Volatile
    private var p2pReceiver: BroadcastReceiver? = null

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var onNetworkChangedCallback: (() -> Unit)? = null

    /**
     * Checks whether the required Wi-Fi Direct permission is granted:
     * - Android 13+ (API 33+): `NEARBY_WIFI_DEVICES` (`neverForLocation`)
     * - Android 7–12 (API 24–32): `ACCESS_FINE_LOCATION`
     */
    fun requiredPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
    }

    fun hasRequiredPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            requiredPermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun generateSecurePassphrase(length: Int = 12): String {
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(PASSPHRASE_ALPHABET[secureRandom.nextInt(PASSPHRASE_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun sanitizeSsidSuffix(suffix: String): String =
        suffix.replace(Regex("[^a-zA-Z0-9_-]"), "").take(14).ifEmpty { "RelayGate" }

    fun buildSafeSsid(suffix: String): String {
        val cleaned = sanitizeSsidSuffix(suffix)
        // Android Wi-Fi Direct requires the prefix "DIRECT-xx-" where xx is 2 alphanumeric characters
        return "DIRECT-RG-$cleaned"
    }

    /**
     * Validates a user-entered WPA2 Wi-Fi Direct passphrase.
     * Blank means auto-generate a secure 12-character passphrase on each AP start.
     * Non-blank passphrases must be 8–63 printable ASCII characters per WPA2-PSK specification.
     */
    fun validatePassphrase(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.length < 8) return "WPA2 password must be at least 8 characters (or leave blank to auto-generate)."
        if (trimmed.length > 63) return "WPA2 password must be 63 characters or fewer."
        if (trimmed.any { it.code !in 32..126 }) {
            return "WPA2 password must contain standard printable ASCII characters only."
        }
        return null
    }

    fun resolveEffectivePassphrase(customPassphrase: String): String {
        val trimmed = customPassphrase.trim()
        return if (trimmed.isNotEmpty() && validatePassphrase(trimmed) == null) {
            trimmed
        } else {
            generateSecurePassphrase(12)
        }
    }

    @SuppressLint("MissingPermission")
    fun startGroup(
        context: Context,
        ssidSuffix: String = "RelayGate",
        customPassphrase: String = "",
        onNetworkChanged: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        onNetworkChangedCallback = onNetworkChanged

        if (!hasRequiredPermission(appCtx)) {
            _state.value = WifiDirectHotspotState(
                status = WifiDirectHotspotStatus.ERROR,
                errorMessage = "Grant Nearby Wi-Fi Devices permission to launch the built-in Wi-Fi Direct Hotspot."
            )
            return
        }

        val manager = appCtx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
        if (manager == null) {
            _state.value = WifiDirectHotspotState(
                status = WifiDirectHotspotStatus.ERROR,
                errorMessage = "Wi-Fi Direct hardware is not available on this device."
            )
            return
        }

        _state.value = _state.value.copy(
            status = WifiDirectHotspotStatus.STARTING,
            errorMessage = null
        )

        ensureInitialized(appCtx, manager)
        val channel = p2pChannel ?: run {
            _state.value = WifiDirectHotspotState(
                status = WifiDirectHotspotStatus.ERROR,
                errorMessage = "Unable to initialize Wi-Fi Direct channel."
            )
            return
        }

        val actionListener = object : WifiP2pManager.ActionListener {
            override fun onSuccess() {
                requestGroupSnapshot(manager, channel)
                onNetworkChangedCallback?.invoke()
            }

            override fun onFailure(reason: Int) {
                val reasonMsg = mapP2pFailureReason(reason)
                // If a group already exists (BUSY), query it instead of failing blindly
                if (reason == WifiP2pManager.BUSY) {
                    requestGroupSnapshot(manager, channel, fallbackError = reasonMsg)
                } else {
                    _state.value = WifiDirectHotspotState(
                        status = WifiDirectHotspotStatus.ERROR,
                        errorMessage = reasonMsg
                    )
                }
            }
        }

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val desiredSsid = buildSafeSsid(ssidSuffix)
                val passphrase = resolveEffectivePassphrase(customPassphrase)
                val config = WifiP2pConfig.Builder()
                    .setNetworkName(desiredSsid)
                    .setPassphrase(passphrase)
                    .build()
                manager.createGroup(channel, config, actionListener)
            } else {
                manager.createGroup(channel, actionListener)
            }
        }.onFailure { err ->
            _state.value = WifiDirectHotspotState(
                status = WifiDirectHotspotStatus.ERROR,
                errorMessage = err.message ?: "Failed to create Wi-Fi Direct hotspot group."
            )
        }
    }

    /**
     * Cleanly tears down the active Wi-Fi Direct group (if any) and recreates it with updated
     * SSID and WPA2 passphrase credentials.
     */
    @SuppressLint("MissingPermission")
    fun restartGroup(
        context: Context,
        ssidSuffix: String,
        customPassphrase: String = "",
        onNetworkChanged: (() -> Unit)? = null
    ) {
        val appCtx = context.applicationContext
        val manager = p2pManager
        val channel = p2pChannel
        if (manager != null && channel != null && _state.value.status != WifiDirectHotspotStatus.OFF) {
            _state.value = _state.value.copy(
                status = WifiDirectHotspotStatus.STARTING,
                errorMessage = null
            )
            runCatching {
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        startGroup(appCtx, ssidSuffix, customPassphrase, onNetworkChanged)
                    }

                    override fun onFailure(reason: Int) {
                        startGroup(appCtx, ssidSuffix, customPassphrase, onNetworkChanged)
                    }
                })
            }.onFailure {
                startGroup(appCtx, ssidSuffix, customPassphrase, onNetworkChanged)
            }
        } else {
            startGroup(appCtx, ssidSuffix, customPassphrase, onNetworkChanged)
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshGroupInfo(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        if (!hasRequiredPermission(appCtx)) return
        val manager = p2pManager ?: (appCtx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager) ?: return
        ensureInitialized(appCtx, manager)
        val channel = p2pChannel ?: return
        requestGroupSnapshot(manager, channel)
    }

    @SuppressLint("MissingPermission")
    fun stopGroup(context: Context? = null) {
        val appCtx = context?.applicationContext ?: appContextRef
        val manager = p2pManager
        val channel = p2pChannel
        unregisterReceiver(appCtx)
        _state.value = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
        var callbackDispatched = false
        if (manager != null && channel != null) {
            callbackDispatched = runCatching {
                manager.removeGroup(channel, object : WifiP2pManager.ActionListener {
                    override fun onSuccess() {
                        onNetworkChangedCallback?.invoke()
                    }

                    override fun onFailure(reason: Int) {
                        onNetworkChangedCallback?.invoke()
                    }
                })
                true
            }.getOrDefault(false)
        }
        if (!callbackDispatched) {
            onNetworkChangedCallback?.invoke()
        }
    }

    private fun ensureInitialized(appCtx: Context, manager: WifiP2pManager) {
        p2pManager = manager
        if (p2pChannel == null) {
            p2pChannel = manager.initialize(appCtx, Looper.getMainLooper()) {
                p2pChannel = null
                if (_state.value.status == WifiDirectHotspotStatus.ACTIVE) {
                    _state.value = WifiDirectHotspotState(
                        status = WifiDirectHotspotStatus.OFF,
                        errorMessage = "Wi-Fi Direct channel disconnected by system."
                    )
                }
            }
        }
        if (p2pReceiver == null) {
            val receiver = object : BroadcastReceiver() {
                @SuppressLint("MissingPermission")
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    when (intent?.action) {
                        WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                            val p2pState = intent.getIntExtra(
                                WifiP2pManager.EXTRA_WIFI_STATE,
                                WifiP2pManager.WIFI_P2P_STATE_DISABLED
                            )
                            val enabled = p2pState == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                            _state.value = _state.value.copy(
                                isP2pEnabled = enabled,
                                errorMessage = if (!enabled && _state.value.status != WifiDirectHotspotStatus.OFF) {
                                    "Turn on Wi-Fi on this Host phone to run the Wi-Fi Direct Hotspot."
                                } else {
                                    _state.value.errorMessage
                                }
                            )
                        }
                        WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                            val ch = p2pChannel ?: return
                            if (ctx != null && hasRequiredPermission(ctx)) {
                                requestGroupSnapshot(manager, ch)
                                onNetworkChangedCallback?.invoke()
                            }
                        }
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    @Suppress("DEPRECATION")
                    appCtx.registerReceiver(receiver, filter)
                }
                p2pReceiver = receiver
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun requestGroupSnapshot(
        manager: WifiP2pManager,
        channel: WifiP2pManager.Channel,
        fallbackError: String? = null
    ) {
        runCatching {
            manager.requestGroupInfo(channel) { group ->
                if (group != null && !group.networkName.isNullOrBlank()) {
                    val ownerIp = resolveCurrentP2pIpv4() ?: DEFAULT_GROUP_OWNER_IP
                    _state.value = WifiDirectHotspotState(
                        status = WifiDirectHotspotStatus.ACTIVE,
                        ssid = group.networkName,
                        passphrase = group.passphrase,
                        groupOwnerIp = ownerIp,
                        connectedPeerCount = group.clientList?.size ?: 0,
                        isP2pEnabled = true,
                        errorMessage = null
                    )
                    onNetworkChangedCallback?.invoke()
                } else if (fallbackError != null) {
                    _state.value = WifiDirectHotspotState(
                        status = WifiDirectHotspotStatus.ERROR,
                        errorMessage = fallbackError
                    )
                } else if (_state.value.status == WifiDirectHotspotStatus.ACTIVE) {
                    _state.value = WifiDirectHotspotState(status = WifiDirectHotspotStatus.OFF)
                    onNetworkChangedCallback?.invoke()
                }
            }
        }
    }

    private fun resolveCurrentP2pIpv4(): String? {
        return runCatching {
            val ifaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            while (ifaces.hasMoreElements()) {
                val nif = ifaces.nextElement()
                if (!nif.isUp || nif.isLoopback) continue
                val lower = nif.name.lowercase()
                if (lower.startsWith("p2p")) {
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is java.net.Inet4Address && !addr.isLoopbackAddress) {
                            return@runCatching addr.hostAddress
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun unregisterReceiver(appCtx: Context?) {
        val receiver = p2pReceiver ?: return
        p2pReceiver = null
        if (appCtx != null) {
            runCatching { appCtx.unregisterReceiver(receiver) }
        }
    }

    private fun mapP2pFailureReason(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED ->
            "Wi-Fi Direct is not supported by this device's Wi-Fi chipset."
        WifiP2pManager.BUSY ->
            "Wi-Fi Direct radio is busy. Ensure Wi-Fi is ON and try again."
        else ->
            "Could not start Wi-Fi Direct Hotspot. Make sure Wi-Fi is turned ON (you can stay on Mobile Data + VPN)."
    }
}
