package com.example.network

import com.example.model.TrustedHotspotRule

/**
 * Pure-JVM matching, normalization, cooldown, and adaptive scan-interval rules
 * for the [com.example.service.TrustedHotspotHandshakeService].
 */
object TrustedHotspotMatcher {

    const val RELAYGATE_DIRECT_PREFIX = "DIRECT-RG-"
    const val SCAN_INTERVAL_ACTIVE_MS = 10_000L
    const val SCAN_INTERVAL_CONNECTED_MS = 45_000L
    const val SCAN_INTERVAL_IDLE_SCREEN_OFF_MS = 30_000L
    const val HANDSHAKE_RETRY_COOLDOWN_MS = 8_000L

    private val BSSID_REGEX = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
    private val INVALID_BSSIDS = setOf(
        "00:00:00:00:00:00",
        "02:00:00:00:00:00",
        "FF:FF:FF:FF:FF:FF"
    )

    fun normalizeSsid(raw: String?): String? {
        if (raw == null) return null
        var s = raw.trim()
        if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length - 1).trim()
        }
        if (s.isEmpty()) return null
        if (s.equals("<unknown ssid>", ignoreCase = true)) return null
        if (s.equals("null", ignoreCase = true)) return null
        if (s == "0x") return null
        return s
    }

    fun normalizeBssid(raw: String?): String? {
        val clean = raw?.trim()?.uppercase()?.replace('-', ':') ?: return null
        if (!BSSID_REGEX.matches(clean)) return null
        if (clean in INVALID_BSSIDS) return null
        return clean
    }

    fun isRelayGateDirectSsid(ssid: String?): Boolean {
        val norm = normalizeSsid(ssid) ?: return false
        return norm.startsWith(RELAYGATE_DIRECT_PREFIX, ignoreCase = true)
    }

    fun validateAndBuildRule(
        rawSsid: String,
        rawBssid: String? = null,
        rawPreferredHostIp: String? = null,
        note: String = ""
    ): Pair<TrustedHotspotRule?, String?> {
        val ssid = normalizeSsid(rawSsid)
            ?: return null to "Enter a valid Wi-Fi SSID name (e.g. DIRECT-RG-RelayGate or HomeHotspot)."
        if (ssid.length > 64) {
            return null to "SSID must be 64 characters or fewer."
        }

        val trimmedBssid = rawBssid?.trim().orEmpty()
        val parsedBssid = if (trimmedBssid.isEmpty()) {
            null
        } else {
            normalizeBssid(trimmedBssid)
                ?: return null to "Enter a valid router BSSID (e.g. AA:BB:CC:DD:EE:FF) or leave blank."
        }

        val trimmedIp = rawPreferredHostIp?.trim().orEmpty()
        val parsedIp = if (trimmedIp.isEmpty()) {
            null
        } else {
            if (!ProxySecurityGuard.isPrivateLanIpv4(trimmedIp)) {
                return null to "Preferred Host IP must be a private LAN IPv4 (e.g. 192.168.49.1) or blank."
            }
            trimmedIp
        }

        return TrustedHotspotRule(
            ssid = ssid,
            bssid = parsedBssid,
            preferredHostIp = parsedIp,
            note = note.trim().take(60)
        ) to null
    }

    fun matchesRule(rule: TrustedHotspotRule, ssid: String?, bssid: String?): Boolean {
        val normSsid = normalizeSsid(ssid) ?: return false
        if (!normSsid.equals(rule.normalizedSsid, ignoreCase = true)) return false
        val pinnedBssid = normalizeBssid(rule.normalizedBssid) ?: return true
        val observedBssid = normalizeBssid(bssid) ?: return false
        return observedBssid.equals(pinnedBssid, ignoreCase = true)
    }

    fun findMatchingRule(
        ssid: String?,
        bssid: String?,
        rules: List<TrustedHotspotRule>,
        trustRelayGateDirectHotspots: Boolean
    ): TrustedHotspotRule? {
        val normSsid = normalizeSsid(ssid) ?: return null
        // Prefer BSSID-pinned exact matches first, then SSID-wide rules.
        val bssidExact = rules.firstOrNull { rule ->
            rule.normalizedBssid != null && matchesRule(rule, normSsid, bssid)
        }
        if (bssidExact != null) return bssidExact

        val ssidMatch = rules.firstOrNull { rule ->
            rule.normalizedBssid == null && matchesRule(rule, normSsid, bssid)
        }
        if (ssidMatch != null) return ssidMatch

        if (trustRelayGateDirectHotspots && isRelayGateDirectSsid(normSsid)) {
            return TrustedHotspotRule(
                ssid = normSsid,
                bssid = null,
                preferredHostIp = WifiDirectHotspotManager.DEFAULT_GROUP_OWNER_IP,
                note = "Built-in RelayGate Wi-Fi Direct"
            )
        }
        return null
    }

    fun shouldAttemptHandshake(
        matchedRule: TrustedHotspotRule?,
        alreadyConnected: Boolean,
        isConnectingOrReconnecting: Boolean,
        hostGatewayActive: Boolean,
        lastHandshakeAttemptMs: Long,
        nowMs: Long,
        bypassCooldown: Boolean = false,
        cooldownMs: Long = HANDSHAKE_RETRY_COOLDOWN_MS
    ): Boolean {
        if (matchedRule == null) return false
        if (hostGatewayActive) return false
        if (alreadyConnected || isConnectingOrReconnecting) return false
        if (!bypassCooldown && lastHandshakeAttemptMs > 0L && (nowMs - lastHandshakeAttemptMs) < cooldownMs) {
            return false
        }
        return true
    }

    fun computeScanIntervalMs(
        isScreenInteractive: Boolean,
        isTunnelConnected: Boolean,
        isWifiEnabled: Boolean
    ): Long = when {
        !isWifiEnabled -> SCAN_INTERVAL_IDLE_SCREEN_OFF_MS
        isTunnelConnected -> SCAN_INTERVAL_CONNECTED_MS
        !isScreenInteractive -> SCAN_INTERVAL_IDLE_SCREEN_OFF_MS
        else -> SCAN_INTERVAL_ACTIVE_MS
    }
}
