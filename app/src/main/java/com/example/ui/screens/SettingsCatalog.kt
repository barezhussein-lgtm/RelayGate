package com.example.ui.screens

import androidx.compose.runtime.Immutable
import com.example.model.AppRole
import com.example.model.ClientSplitTunnelMode
import com.example.model.GatewayConfig

enum class SettingsRoleScope {
    HOST,
    CLIENT,
    SHARED
}

enum class SettingsCategory(
    val id: String,
    val scope: SettingsRoleScope,
    val title: String,
    val shortHint: String
) {
    HOST_PORTS_BINDING(
        id = "host_ports_binding",
        scope = SettingsRoleScope.HOST,
        title = "Ports, Binding & Identity",
        shortHint = "HTTP/SOCKS5/DNS ports, bind interface & Wi-Fi Direct credentials"
    ),
    HOST_DNS_PRIVACY(
        id = "host_dns_privacy",
        scope = SettingsRoleScope.HOST,
        title = "DNS, Privacy & Domain Rules",
        shortHint = "Private DNS server, DoH providers, Ad Shield & domain routing"
    ),
    HOST_UPSTREAM_ENGINES(
        id = "host_upstream_engines",
        scope = SettingsRoleScope.HOST,
        title = "Upstream VPN & Engines",
        shortHint = "Upstream VPN chaining, Auto-Tuning, QoS, Zero-Config & standby"
    ),
    HOST_ACCESS_SECURITY(
        id = "host_access_security",
        scope = SettingsRoleScope.HOST,
        title = "Access Control & Security",
        shortHint = "Kill switch, VPN socket pinning, IP/MAC ACLs & Proxy Auth"
    ),
    CLIENT_TUNNEL_DATA(
        id = "client_tunnel_data",
        scope = SettingsRoleScope.CLIENT,
        title = "Tunnel & Data Handling",
        shortHint = "Routing ports, MTU, session cap, IPv6/QUIC guard & Always-On VPN"
    ),
    CLIENT_SPLIT_TUNNELING(
        id = "client_split_tunneling",
        scope = SettingsRoleScope.CLIENT,
        title = "Split Tunneling",
        shortHint = "Per-app VPN bypass or include exceptions"
    ),
    CLIENT_TRUSTED_HOTSPOTS(
        id = "client_trusted_hotspots",
        scope = SettingsRoleScope.CLIENT,
        title = "Trusted Hotspots & Handshake",
        shortHint = "Background Wi-Fi scanner and automatic tunnel handshake rules"
    ),
    CLIENT_TUNING_DNS(
        id = "client_tuning_dns",
        scope = SettingsRoleScope.CLIENT,
        title = "Client Auto-Tuning & DNS",
        shortHint = "Auto-Tuning goal, DoH resolver & Ad Shield"
    ),
    SHARED_APPEARANCE(
        id = "shared_appearance",
        scope = SettingsRoleScope.SHARED,
        title = "Appearance & Display",
        shortHint = "Theme mode, AMOLED pitch-black, Material You & refresh rate"
    ),
    SHARED_SYSTEM_RESET(
        id = "shared_system_reset",
        scope = SettingsRoleScope.SHARED,
        title = "System, Quick Tile & Reset",
        shortHint = "Quick Settings Tile, battery optimization & lean defaults reset"
    );

    companion object {
        fun fromId(id: String?): SettingsCategory? =
            entries.firstOrNull { it.id == id }
    }
}

@Immutable
data class SettingsHubSections(
    val primaryTitle: String,
    val primaryCategories: List<SettingsCategory>,
    val sharedCategories: List<SettingsCategory>,
    val inactiveTitle: String,
    val inactiveCategories: List<SettingsCategory>
)

@Immutable
data class SettingsQuickToggleSpec(
    val id: String,
    val label: String,
    val checked: Boolean,
    val testTag: String
)

@Immutable
data class SettingsSearchEntry(
    val id: String,
    val category: SettingsCategory,
    val title: String,
    val subtitle: String,
    val keywords: String,
    val valueBadge: String? = null,
    val isToggle: Boolean = false,
    val checked: Boolean = false
)

object SettingsCatalog {

    private val hostCategories = listOf(
        SettingsCategory.HOST_PORTS_BINDING,
        SettingsCategory.HOST_DNS_PRIVACY,
        SettingsCategory.HOST_UPSTREAM_ENGINES,
        SettingsCategory.HOST_ACCESS_SECURITY
    )

    private val clientCategories = listOf(
        SettingsCategory.CLIENT_TUNNEL_DATA,
        SettingsCategory.CLIENT_SPLIT_TUNNELING,
        SettingsCategory.CLIENT_TRUSTED_HOTSPOTS,
        SettingsCategory.CLIENT_TUNING_DNS
    )

    private val sharedCategories = listOf(
        SettingsCategory.SHARED_APPEARANCE,
        SettingsCategory.SHARED_SYSTEM_RESET
    )

    fun sectionsForRole(role: AppRole): SettingsHubSections = when (role) {
        AppRole.HOST -> SettingsHubSections(
            primaryTitle = "Host Gateway",
            primaryCategories = hostCategories,
            sharedCategories = sharedCategories,
            inactiveTitle = "Client Mode Settings",
            inactiveCategories = clientCategories
        )
        AppRole.CLIENT -> SettingsHubSections(
            primaryTitle = "Client Tunnel",
            primaryCategories = clientCategories,
            sharedCategories = sharedCategories,
            inactiveTitle = "Host Gateway Settings",
            inactiveCategories = hostCategories
        )
    }

    fun defaultCategoryForRole(role: AppRole): SettingsCategory = when (role) {
        AppRole.HOST -> SettingsCategory.HOST_PORTS_BINDING
        AppRole.CLIENT -> SettingsCategory.CLIENT_TUNNEL_DATA
    }

    fun categorySummary(
        category: SettingsCategory,
        config: GatewayConfig,
        isIgnoringBatteryOptimizations: Boolean = true
    ): String = when (category) {
        SettingsCategory.HOST_PORTS_BINDING ->
            "${config.httpPort} · ${config.socksPort} · ${config.dnsPort} • Bind ${config.bindAddress}"

        SettingsCategory.HOST_DNS_PRIVACY -> buildString {
            append(config.effectiveDohDisplayName())
            append(if (config.proxyDnsViaDoh) " • Strict DoH" else "")
            if (config.adTrackerShieldEnabled) append(" • Ad Shield")
            if (config.domainRoutingRules.isNotEmpty()) {
                append(" • ${config.domainRoutingRules.size} rules")
            }
        }

        SettingsCategory.HOST_UPSTREAM_ENGINES -> buildString {
            append(config.throughputProfile.label)
            if (config.autoTuningEnabled) append(" • Auto-Tune ON")
            if (config.qosEnabled) append(" • QoS ON")
            if (config.hasUpstreamVpnProxyConfigured) append(" • Upstream Chained")
            if (config.zeroConfigEnabled) append(" • Zero-Config")
        }

        SettingsCategory.HOST_ACCESS_SECURITY -> buildString {
            append(if (config.requireVpnKillSwitch) "Kill Switch ON" else "Warn Fail-Open")
            append(" • ${config.accessControlMode.label}")
            if (config.accessRules.isNotEmpty()) append(" (${config.accessRules.size})")
            if (config.authEnabled) append(" • Proxy Auth ON")
        }

        SettingsCategory.CLIENT_TUNNEL_DATA -> buildString {
            append(config.clientPortSelection.shortLabel)
            append(" • MTU ${config.clientDataSettings.normalizedMtu}")
            if (config.clientSessionDataLimitMb > 0) {
                append(" • Cap ${config.clientSessionDataLimitMb} MB")
            } else {
                append(" • No Cap")
            }
            if (config.clientAutoReconnect) append(" • Auto-Reconnect")
        }

        SettingsCategory.CLIENT_SPLIT_TUNNELING -> when (config.clientSplitTunnelMode) {
            ClientSplitTunnelMode.OFF -> "All apps routed through tunnel"
            ClientSplitTunnelMode.EXCLUDE ->
                "Bypassing ${config.clientSplitTunnelPackages.size} selected app(s)"
            ClientSplitTunnelMode.INCLUDE_ONLY ->
                "Routing only ${config.clientSplitTunnelPackages.size} selected app(s)"
        }

        SettingsCategory.CLIENT_TRUSTED_HOTSPOTS -> {
            val status = if (config.trustedHotspotAutoHandshakeEnabled) "Auto-Handshake ON" else "Manual"
            val rules = config.trustedHotspots.size
            "$status • $rules saved network${if (rules == 1) "" else "s"}"
        }

        SettingsCategory.CLIENT_TUNING_DNS -> buildString {
            append(if (config.autoTuningEnabled) "Auto-Tune (${config.autoTuningGoal.shortLabel})" else "Auto-Tune OFF")
            append(" • ${config.effectiveDohDisplayName()}")
        }

        SettingsCategory.SHARED_APPEARANCE -> {
            val matYou = if (config.materialYouEnabled) "Material You" else "Signature"
            "${config.themeMode.label} • $matYou • ${config.refreshRateMode.badge}"
        }

        SettingsCategory.SHARED_SYSTEM_RESET -> {
            val battery = if (isIgnoringBatteryOptimizations) "Battery Exempt" else "Battery Restricted"
            val optional = if (config.activeOptionalFeaturesCount == 0) {
                "Lean Defaults"
            } else {
                "${config.activeOptionalFeaturesCount} optional active"
            }
            "$battery • $optional"
        }
    }

    fun categoryBadge(category: SettingsCategory, config: GatewayConfig): String? = when (category) {
        SettingsCategory.HOST_PORTS_BINDING -> if (config.hasCustomGatewayPorts) "CUSTOM" else null
        SettingsCategory.HOST_DNS_PRIVACY -> if (config.dnsEnabled) "LIVE" else null
        SettingsCategory.HOST_UPSTREAM_ENGINES -> if (config.autoTuningEnabled || config.qosEnabled) "ACTIVE" else null
        SettingsCategory.HOST_ACCESS_SECURITY -> if (config.requireVpnKillSwitch || config.authEnabled) "STRICT" else null
        SettingsCategory.CLIENT_TUNNEL_DATA -> config.clientPortSelection.shortLabel
        SettingsCategory.CLIENT_SPLIT_TUNNELING ->
            if (config.clientSplitTunnelMode == ClientSplitTunnelMode.OFF) null
            else "${config.clientSplitTunnelPackages.size}"
        SettingsCategory.CLIENT_TRUSTED_HOTSPOTS ->
            if (config.trustedHotspotAutoHandshakeEnabled) "ON" else null
        SettingsCategory.CLIENT_TUNING_DNS -> if (config.autoTuningEnabled) "AUTO" else null
        SettingsCategory.SHARED_APPEARANCE -> config.themeMode.label.uppercase()
        SettingsCategory.SHARED_SYSTEM_RESET ->
            if (config.activeOptionalFeaturesCount > 0) "${config.activeOptionalFeaturesCount} ON" else "LEAN"
    }

    fun quickToggles(role: AppRole, config: GatewayConfig): List<SettingsQuickToggleSpec> = when (role) {
        AppRole.HOST -> listOf(
            SettingsQuickToggleSpec(
                id = "qt_auto_tune",
                label = "Auto-Tune",
                checked = config.autoTuningEnabled,
                testTag = "quick_toggle_auto_tune"
            ),
            SettingsQuickToggleSpec(
                id = "qt_force_doh",
                label = "Strict DoH",
                checked = config.proxyDnsViaDoh,
                testTag = "quick_toggle_force_doh"
            ),
            SettingsQuickToggleSpec(
                id = "qt_ad_shield",
                label = "Ad Shield",
                checked = config.adTrackerShieldEnabled,
                testTag = "quick_toggle_ad_shield"
            ),
            SettingsQuickToggleSpec(
                id = "qt_kill_switch",
                label = "Kill Switch",
                checked = config.requireVpnKillSwitch,
                testTag = "quick_toggle_kill_switch"
            ),
            SettingsQuickToggleSpec(
                id = "qt_qos",
                label = "Fair QoS",
                checked = config.qosEnabled,
                testTag = "quick_toggle_qos"
            ),
            SettingsQuickToggleSpec(
                id = "qt_zero_config",
                label = "Zero-Config",
                checked = config.zeroConfigEnabled,
                testTag = "quick_toggle_zero_config"
            ),
            SettingsQuickToggleSpec(
                id = "qt_dns_server",
                label = "Private DNS",
                checked = config.dnsEnabled,
                testTag = "quick_toggle_dns_server"
            )
        )

        AppRole.CLIENT -> listOf(
            SettingsQuickToggleSpec(
                id = "qt_trusted_hotspot",
                label = "Auto-Handshake",
                checked = config.trustedHotspotAutoHandshakeEnabled,
                testTag = "quick_toggle_trusted_hotspot"
            ),
            SettingsQuickToggleSpec(
                id = "qt_auto_tune",
                label = "Auto-Tune",
                checked = config.autoTuningEnabled,
                testTag = "quick_toggle_auto_tune"
            ),
            SettingsQuickToggleSpec(
                id = "qt_client_reconnect",
                label = "Auto-Reconnect",
                checked = config.clientAutoReconnect,
                testTag = "quick_toggle_client_reconnect"
            ),
            SettingsQuickToggleSpec(
                id = "qt_client_ipv6",
                label = "Block IPv6",
                checked = config.clientBlockIpv6Leaks,
                testTag = "quick_toggle_client_ipv6"
            ),
            SettingsQuickToggleSpec(
                id = "qt_client_bypass_lan",
                label = "Bypass LAN",
                checked = config.clientBypassLan,
                testTag = "quick_toggle_client_bypass_lan"
            ),
            SettingsQuickToggleSpec(
                id = "qt_ad_shield",
                label = "Ad Shield",
                checked = config.adTrackerShieldEnabled,
                testTag = "quick_toggle_ad_shield"
            )
        )
    }

    fun buildSearchEntries(
        config: GatewayConfig,
        role: AppRole,
        isIgnoringBatteryOptimizations: Boolean
    ): List<SettingsSearchEntry> {
        val raw = listOf(
            // Host: Ports, Binding & Identity
            SettingsSearchEntry(
                id = "host_service_ports",
                category = SettingsCategory.HOST_PORTS_BINDING,
                title = "Proxy & DNS Service Ports",
                subtitle = "HTTPS :${config.httpPort} • SOCKS5 :${config.socksPort} • DoH :${config.dnsPort}",
                keywords = "port http https socks socks5 dns 8080 1080 5353 reset",
                valueBadge = if (config.hasCustomGatewayPorts) "CUSTOM" else "DEFAULT"
            ),
            SettingsSearchEntry(
                id = "host_bind_interface",
                category = SettingsCategory.HOST_PORTS_BINDING,
                title = "Network Interface Binding",
                subtitle = "Currently bound to ${config.bindAddress}",
                keywords = "bind interface ip hotspot wlan0 usb tether ethernet 0.0.0.0"
            ),
            SettingsSearchEntry(
                id = "host_wifi_direct_identity",
                category = SettingsCategory.HOST_PORTS_BINDING,
                title = "Wi-Fi Direct Name & Password",
                subtitle = "SSID suffix: ${config.wifiDirectSsidSuffix}",
                keywords = "wifi direct ssid passphrase password hotspot name identity"
            ),
            // Host: DNS, Privacy & Domain Rules
            SettingsSearchEntry(
                id = "dns_server_toggle",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "Private DNS (DoH) Server",
                subtitle = "Listen on port :${config.dnsPort} for UDP/TCP encrypted DNS",
                keywords = "private dns doh server port udp tcp bridge",
                isToggle = true,
                checked = config.dnsEnabled
            ),
            SettingsSearchEntry(
                id = "force_doh_toggle",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "Force DNS-over-HTTPS (DoH)",
                subtitle = "Enforce encrypted DoH resolution and block port 53 bypass",
                keywords = "force strict doh dns https encrypted privacy",
                isToggle = true,
                checked = config.proxyDnsViaDoh
            ),
            SettingsSearchEntry(
                id = "ad_shield_toggle",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "Ad & Tracker Privacy Shield",
                subtitle = "Block ads and trackers across DoH, HTTPS, and SOCKS5",
                keywords = "ad block tracker shield privacy custom domains",
                isToggle = true,
                checked = config.adTrackerShieldEnabled
            ),
            SettingsSearchEntry(
                id = "doh_backup_failover_toggle",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "Pinned Backup DoH Failover",
                subtitle = "Pin secondary DoH resolver (${config.dohBackupProvider.displayName})",
                keywords = "backup doh failover secondary quad9 cloudflare google",
                isToggle = true,
                checked = config.dohBackupFailoverEnabled
            ),
            SettingsSearchEntry(
                id = "doh_providers_entry",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "DoH Providers & Custom URL",
                subtitle = "Active: ${config.effectiveDohDisplayName()}",
                keywords = "cloudflare google quad9 adguard nextdns custom doh benchmark"
            ),
            SettingsSearchEntry(
                id = "domain_routing_entry",
                category = SettingsCategory.HOST_DNS_PRIVACY,
                title = "Domain Routing & Speedtest Presets",
                subtitle = "${config.domainRoutingRules.size} custom domain routing rule(s)",
                keywords = "domain routing bypass socks5 speedtest ookla fast netflix"
            ),
            // Host: Upstream VPN & Engines
            SettingsSearchEntry(
                id = "auto_tuning_toggle",
                category = if (role == AppRole.CLIENT) SettingsCategory.CLIENT_TUNING_DNS else SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Auto Tuning Engine",
                subtitle = "Goal: ${config.autoTuningGoal.shortLabel}",
                keywords = "auto tune tuning optimization speed latency balanced stability",
                isToggle = true,
                checked = config.autoTuningEnabled
            ),
            SettingsSearchEntry(
                id = "upstream_vpn_entry",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Upstream VPN Proxy Chaining",
                subtitle = if (config.hasUpstreamVpnProxyConfigured) "Active on ${config.upstreamVpnHost}" else "Route via upstream app SOCKS5/HTTP",
                keywords = "upstream vpn chain proxy singbox v2ray xray clash socks http"
            ),
            SettingsSearchEntry(
                id = "qos_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Multi-Device Fair QoS & Profile",
                subtitle = "Profile: ${config.throughputProfile.label} (${config.backpressureBudgetMb} MB cap)",
                keywords = "qos fairness speed throughput buffer ram max balanced",
                isToggle = true,
                checked = config.qosEnabled
            ),
            SettingsSearchEntry(
                id = "zero_config_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Zero-Config Auto-Detect & Beacon",
                subtitle = "Hotspot auto-detect, PAC endpoint & UDP beacons",
                keywords = "zero config pac qr beacon auto detect",
                isToggle = true,
                checked = config.zeroConfigEnabled
            ),
            SettingsSearchEntry(
                id = "wpad_mdns_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "WPAD & mDNS LAN Discovery",
                subtitle = "Broadcast _wpad._tcp mDNS on hotspot LAN",
                keywords = "wpad mdns discovery lan",
                isToggle = true,
                checked = config.wpadMdnsEnabled
            ),
            SettingsSearchEntry(
                id = "local_proxy_monitor_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Local Proxy Health Monitor",
                subtitle = "Ping local loopback proxy latency automatically",
                keywords = "health monitor ping loopback latency",
                isToggle = true,
                checked = config.localProxyHealthMonitorEnabled
            ),
            SettingsSearchEntry(
                id = "loopback_isolation_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Loopback & Self-Proxy Isolation",
                subtitle = "Prevent recursive self-proxying and hide loopback probes",
                keywords = "loopback isolation 127.0.0.1 recursion",
                isToggle = true,
                checked = config.loopbackIsolationEnabled
            ),
            SettingsSearchEntry(
                id = "audit_logging_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Encrypted Audit Vault Logging",
                subtitle = "AES-256-GCM connection & DNS audit history",
                keywords = "audit vault logging encryption sqlite history",
                isToggle = true,
                checked = config.auditLoggingEnabled
            ),
            SettingsSearchEntry(
                id = "auto_scan_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Background LAN Auto-Discovery",
                subtitle = "Periodically sweep hotspot subnet devices",
                keywords = "lan scan discovery arp subnet",
                isToggle = true,
                checked = config.autoNetworkScanEnabled
            ),
            SettingsSearchEntry(
                id = "idle_standby_toggle",
                category = SettingsCategory.HOST_UPSTREAM_ENGINES,
                title = "Idle Gateway Auto-Standby",
                subtitle = if (config.idleStandbyMinutes > 0) "Standby after ${config.idleStandbyMinutes} min idle" else "Stays active indefinitely",
                keywords = "idle standby sleep timeout battery timer",
                isToggle = true,
                checked = config.idleStandbyMinutes > 0
            ),
            // Host: Access Control & Security
            SettingsSearchEntry(
                id = "kill_switch_toggle",
                category = SettingsCategory.HOST_ACCESS_SECURITY,
                title = "VPN Kill Switch",
                subtitle = "Block hotspot traffic unless VPN or upstream chain is active",
                keywords = "kill switch fail open drop vpn security",
                isToggle = true,
                checked = config.requireVpnKillSwitch
            ),
            SettingsSearchEntry(
                id = "bind_outbound_vpn_toggle",
                category = SettingsCategory.HOST_ACCESS_SECURITY,
                title = "Pin Outbound Traffic to Active VPN",
                subtitle = "Bind upstream sockets directly to phone VPN interface",
                keywords = "pin outbound vpn interface socket binding",
                isToggle = true,
                checked = config.bindOutboundToVpn
            ),
            SettingsSearchEntry(
                id = "access_control_entry",
                category = SettingsCategory.HOST_ACCESS_SECURITY,
                title = "IP & MAC Access Control",
                subtitle = "${config.accessControlMode.label} • ${config.accessRules.size} saved rule(s)",
                keywords = "access control whitelist blacklist mac ip firewall"
            ),
            SettingsSearchEntry(
                id = "proxy_auth_entry",
                category = SettingsCategory.HOST_ACCESS_SECURITY,
                title = "Proxy Authentication (HTTPS & SOCKS5)",
                subtitle = if (config.authEnabled) "Active (${config.authUsername})" else "Disabled",
                keywords = "auth username password basic authentication socks5",
                valueBadge = if (config.authEnabled) "ON" else "OFF"
            ),
            // Client: Tunnel & Data Handling
            SettingsSearchEntry(
                id = "client_mtu_cap_entry",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "Client MTU & Session Data Cap",
                subtitle = "MTU ${config.clientDataSettings.normalizedMtu} • ${if (config.clientSessionDataLimitMb > 0) "${config.clientSessionDataLimitMb} MB cap" else "Unlimited"}",
                keywords = "client mtu 1500 1420 1280 data cap limit vpn",
                valueBadge = "MTU ${config.clientDataSettings.normalizedMtu}"
            ),
            SettingsSearchEntry(
                id = "client_block_ipv6_toggle",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "Block IPv6 DNS & Traffic Leaks",
                subtitle = "Drop IPv6 packets when tunneling over IPv4 host",
                keywords = "client ipv6 leak guard block vpn",
                isToggle = true,
                checked = config.clientBlockIpv6Leaks
            ),
            SettingsSearchEntry(
                id = "client_quic_failover_toggle",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "QUIC -> TCP Fast Failover",
                subtitle = "Fall back UDP/443 QUIC traffic to reliable TLS/TCP",
                keywords = "client quic udp 443 tcp failover",
                isToggle = true,
                checked = config.clientQuicFastFailover
            ),
            SettingsSearchEntry(
                id = "client_bypass_lan_toggle",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "Bypass Private LAN Subnets",
                subtitle = "Keep local printers, routers, and LAN hosts direct",
                keywords = "client bypass lan local subnet private",
                isToggle = true,
                checked = config.clientBypassLan
            ),
            SettingsSearchEntry(
                id = "client_auto_reconnect_toggle",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "Auto-Reconnect & Host Watchdog",
                subtitle = "Recover client tunnel across Wi-Fi switches and detect offline hosts",
                keywords = "client auto reconnect watchdog host disconnect",
                isToggle = true,
                checked = config.clientAutoReconnect
            ),
            SettingsSearchEntry(
                id = "client_metered_saver_toggle",
                category = SettingsCategory.CLIENT_TUNNEL_DATA,
                title = "Metered Hotspot Data Saver",
                subtitle = "Trim background keepalives on metered connections",
                keywords = "client metered data saver battery",
                isToggle = true,
                checked = config.clientMeteredDataSaver
            ),
            // Client: Split Tunneling
            SettingsSearchEntry(
                id = "client_split_tunnel_entry",
                category = SettingsCategory.CLIENT_SPLIT_TUNNELING,
                title = "Per-App Split Tunneling",
                subtitle = categorySummary(SettingsCategory.CLIENT_SPLIT_TUNNELING, config),
                keywords = "split tunnel apps bypass exclude include per app"
            ),
            // Client: Trusted Hotspots
            SettingsSearchEntry(
                id = "trusted_hotspot_toggle",
                category = SettingsCategory.CLIENT_TRUSTED_HOTSPOTS,
                title = "Trusted Hotspot Auto-Handshake",
                subtitle = "Automatically connect tunnel when trusted Wi-Fi SSID appears",
                keywords = "trusted hotspot wifi ssid bssid auto handshake background scan",
                isToggle = true,
                checked = config.trustedHotspotAutoHandshakeEnabled
            ),
            SettingsSearchEntry(
                id = "trust_wifi_direct_toggle",
                category = SettingsCategory.CLIENT_TRUSTED_HOTSPOTS,
                title = "Trust RelayGate Wi-Fi Direct Hotspots",
                subtitle = "Auto-trust DIRECT-xx-RelayGate access points",
                keywords = "trusted hotspot wifi direct ssid relaygate",
                isToggle = true,
                checked = config.trustRelayGateDirectHotspots
            ),
            // Shared: Appearance & Display
            SettingsSearchEntry(
                id = "appearance_theme_entry",
                category = SettingsCategory.SHARED_APPEARANCE,
                title = "Theme Mode & Refresh Rate",
                subtitle = "${config.themeMode.label} • ${config.refreshRateMode.label}",
                keywords = "theme dark light amoled system refresh rate 60 90 120 hz arr"
            ),
            SettingsSearchEntry(
                id = "material_you_toggle",
                category = SettingsCategory.SHARED_APPEARANCE,
                title = "Material You Dynamic Color",
                subtitle = "Adapt app colors to Android wallpaper palette",
                keywords = "material you dynamic color wallpaper palette",
                isToggle = true,
                checked = config.materialYouEnabled
            ),
            SettingsSearchEntry(
                id = "amoled_system_toggle",
                category = SettingsCategory.SHARED_APPEARANCE,
                title = "AMOLED Pitch-Black in System Dark",
                subtitle = "Use pure #000000 surfaces when device uses System Dark",
                keywords = "amoled pitch black oled dark system",
                isToggle = true,
                checked = config.amoledDarkWhenSystem
            ),
            // Shared: System & Reset
            SettingsSearchEntry(
                id = "system_battery_tile_entry",
                category = SettingsCategory.SHARED_SYSTEM_RESET,
                title = "Battery Exemption & Quick Tile",
                subtitle = if (isIgnoringBatteryOptimizations) "Battery unrestricted" else "Tap to exempt from battery optimization",
                keywords = "battery optimization quick settings tile background protection"
            ),
            SettingsSearchEntry(
                id = "system_reset_optional_entry",
                category = SettingsCategory.SHARED_SYSTEM_RESET,
                title = "Reset Optional Add-Ons to Lean Defaults",
                subtitle = "${config.activeOptionalFeaturesCount} optional module(s) currently active",
                keywords = "reset optional modules lean defaults off disable all"
            )
        )

        val scopeOrder = when (role) {
            AppRole.HOST -> mapOf(
                SettingsRoleScope.HOST to 0,
                SettingsRoleScope.SHARED to 1,
                SettingsRoleScope.CLIENT to 2
            )
            AppRole.CLIENT -> mapOf(
                SettingsRoleScope.CLIENT to 0,
                SettingsRoleScope.SHARED to 1,
                SettingsRoleScope.HOST to 2
            )
        }
        return raw.sortedBy { scopeOrder[it.category.scope] ?: 1 }
    }

    fun filterSearchEntries(
        entries: List<SettingsSearchEntry>,
        query: String
    ): List<SettingsSearchEntry> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        return entries.filter { item ->
            val haystack = "${item.title} ${item.subtitle} ${item.keywords} ${item.category.title}".lowercase()
            tokens.all { token -> haystack.contains(token) }
        }
    }
}
