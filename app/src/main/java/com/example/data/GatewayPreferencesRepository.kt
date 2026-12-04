package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.audit.AuditCryptoEngine
import com.example.model.AccessAddressType
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.model.AppRole
import com.example.model.AutoTuningGoal
import com.example.model.ClientSplitTunnelMode
import com.example.model.ClientVpnDataSettings
import com.example.model.CustomDohProviderEntry
import com.example.model.DohProvider
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.RefreshRateMode
import com.example.model.ThemeMode
import com.example.model.TrustedHotspotRule
import com.example.network.ProxySecurityGuard
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.gatewayDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "relaygate_config"
)

class GatewayPreferencesRepository(context: Context) {

    private val context: Context = context.applicationContext

    companion object {
        @Volatile
        private var instance: GatewayPreferencesRepository? = null

        fun getInstance(context: Context): GatewayPreferencesRepository {
            return instance ?: synchronized(this) {
                instance ?: GatewayPreferencesRepository(context.applicationContext).also { instance = it }
            }
        }
    }

    @Volatile
    private var cachedAuthCipher: String? = null
    @Volatile
    private var cachedAuthPlain: String = ""

    @Volatile
    private var cachedWifiCipher: String? = null
    @Volatile
    private var cachedWifiPlain: String = ""

    private fun decryptAuthPasswordCached(cipher: String): String {
        if (cipher.isEmpty()) return ""
        if (cipher == cachedAuthCipher) return cachedAuthPlain
        val plain = AuditCryptoEngine.decryptSecret(cipher)
        cachedAuthCipher = cipher
        cachedAuthPlain = plain
        return plain
    }

    private fun decryptWifiPassphraseCached(cipher: String): String {
        if (cipher.isEmpty()) return ""
        if (cipher == cachedWifiCipher) return cachedWifiPlain
        val plain = AuditCryptoEngine.decryptSecret(cipher)
        cachedWifiCipher = cipher
        cachedWifiPlain = plain
        return plain
    }

    private object Keys {
        val HTTP_ENABLED = booleanPreferencesKey("http_enabled")
        val HTTP_PORT = intPreferencesKey("http_port")
        val SOCKS_ENABLED = booleanPreferencesKey("socks_enabled")
        val SOCKS_PORT = intPreferencesKey("socks_port")
        val DNS_ENABLED = booleanPreferencesKey("dns_enabled")
        val DNS_PORT = intPreferencesKey("dns_port")
        val BIND_ADDRESS = stringPreferencesKey("bind_address")
        val DOH_PROVIDER = stringPreferencesKey("doh_provider")
        val CUSTOM_DOH_URL = stringPreferencesKey("custom_doh_url")
        val CUSTOM_DOH_PROVIDERS = stringSetPreferencesKey("custom_doh_providers_v1")
        val ACTIVE_CUSTOM_DOH_ID = stringPreferencesKey("active_custom_doh_id_v1")
        val PROXY_DNS_VIA_DOH = booleanPreferencesKey("proxy_dns_via_doh")
        val REQUIRE_VPN_KILL_SWITCH = booleanPreferencesKey("require_vpn_kill_switch")
        val AD_TRACKER_SHIELD = booleanPreferencesKey("ad_tracker_shield")
        val CUSTOM_BLOCKED_DOMAINS = stringSetPreferencesKey("custom_blocked_domains")
        val LEGACY_BLOCKED_CLIENT_IPS = stringSetPreferencesKey("blocked_client_ips")
        val ACCESS_CONTROL_MODE = stringPreferencesKey("access_control_mode")
        val ACCESS_RULES = stringSetPreferencesKey("access_rules_v2")
        val DOMAIN_ROUTING_RULES = stringSetPreferencesKey("domain_routing_rules_v1")
        val AUTH_ENABLED = booleanPreferencesKey("auth_enabled")
        val AUTH_USERNAME = stringPreferencesKey("auth_username")
        val AUTH_PASSWORD = stringPreferencesKey("auth_password")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val MATERIAL_YOU_ENABLED = booleanPreferencesKey("material_you_enabled_v1")
        val AMOLED_DARK_WHEN_SYSTEM = booleanPreferencesKey("amoled_dark_when_system_v1")
        val REFRESH_RATE_MODE = stringPreferencesKey("refresh_rate_mode_v1")
        val BACKPRESSURE_BUDGET_MB = intPreferencesKey("backpressure_budget_mb_v1")
        val GATEWAY_DESIRED_RUNNING = booleanPreferencesKey("gateway_desired_running_v1")
        val QOS_ENABLED = booleanPreferencesKey("qos_enabled_v1")
        val THROUGHPUT_PROFILE = stringPreferencesKey("throughput_profile_v1")
        val CLIENT_PRIORITIES = stringSetPreferencesKey("client_priorities_v1")
        val AUTO_NETWORK_SCAN_ENABLED = booleanPreferencesKey("auto_network_scan_enabled_v1")
        val AUDIT_LOGGING_ENABLED = booleanPreferencesKey("audit_logging_enabled_v1")
        val ZERO_CONFIG_ENABLED = booleanPreferencesKey("zero_config_enabled_v1")
        val WPAD_MDNS_ENABLED = booleanPreferencesKey("wpad_mdns_enabled_v1")
        val LOCAL_PROXY_HEALTH_MONITOR_ENABLED = booleanPreferencesKey("local_proxy_health_monitor_enabled_v1")
        val LOOPBACK_ISOLATION_ENABLED = booleanPreferencesKey("loopback_isolation_enabled_v1")
        val APP_ROLE = stringPreferencesKey("app_role_v1")
        val WIFI_DIRECT_SSID_SUFFIX = stringPreferencesKey("wifi_direct_ssid_suffix_v1")
        val WIFI_DIRECT_PASSPHRASE = stringPreferencesKey("wifi_direct_passphrase_v1")
        val BIND_OUTBOUND_TO_VPN = booleanPreferencesKey("bind_outbound_to_vpn_v1")
        val UPSTREAM_VPN_PROXY_ENABLED = booleanPreferencesKey("upstream_vpn_proxy_enabled_v1")
        val UPSTREAM_VPN_HOST = stringPreferencesKey("upstream_vpn_host_v1")
        val UPSTREAM_VPN_SOCKS_PORT = intPreferencesKey("upstream_vpn_socks_port_v1")
        val UPSTREAM_VPN_HTTP_PORT = intPreferencesKey("upstream_vpn_http_port_v1")
        val LAST_CLIENT_HOST_IP = stringPreferencesKey("last_client_host_ip_v1")
        val LAST_CLIENT_HTTP_PORT = intPreferencesKey("last_client_http_port_v1")
        val LAST_CLIENT_SOCKS_PORT = intPreferencesKey("last_client_socks_port_v1")
        val LAST_CLIENT_DNS_PORT = intPreferencesKey("last_client_dns_port_v1")
        val CLIENT_USE_HTTP_PORT = booleanPreferencesKey("client_use_http_port_v1")
        val CLIENT_USE_SOCKS_PORT = booleanPreferencesKey("client_use_socks_port_v1")
        val CLIENT_USE_DNS_PORT = booleanPreferencesKey("client_use_dns_port_v1")
        val CLIENT_MTU = intPreferencesKey("client_mtu_v1")
        val CLIENT_BYPASS_LAN = booleanPreferencesKey("client_bypass_lan_v1")
        val CLIENT_BLOCK_IPV6_LEAKS = booleanPreferencesKey("client_block_ipv6_leaks_v1")
        val CLIENT_AUTO_RECONNECT = booleanPreferencesKey("client_auto_reconnect_v1")
        val CLIENT_QUIC_FAST_FAILOVER = booleanPreferencesKey("client_quic_fast_failover_v1")
        val CLIENT_METERED_DATA_SAVER = booleanPreferencesKey("client_metered_data_saver_v1")
        val CLIENT_SESSION_DATA_LIMIT_MB = intPreferencesKey("client_session_data_limit_mb_v1")
        val CLIENT_SPLIT_TUNNEL_MODE = stringPreferencesKey("client_split_tunnel_mode_v1")
        val CLIENT_SPLIT_TUNNEL_PACKAGES = stringSetPreferencesKey("client_split_tunnel_packages_v1")
        val AUTO_TUNING_ENABLED = booleanPreferencesKey("auto_tuning_enabled_v1")
        val AUTO_TUNING_GOAL = stringPreferencesKey("auto_tuning_goal_v1")
        val AUTO_TUNE_PROXY_QOS = booleanPreferencesKey("auto_tune_proxy_qos_v1")
        val AUTO_TUNE_CLIENT_VPN = booleanPreferencesKey("auto_tune_client_vpn_v1")
        val AUTO_TUNE_DOH_PROVIDER = booleanPreferencesKey("auto_tune_doh_provider_v1")
        val AUTO_TUNE_SAFETY_DISCOVERY = booleanPreferencesKey("auto_tune_safety_discovery_v1")
        val AUTO_TUNING_BASELINE_RAW = stringPreferencesKey("auto_tuning_baseline_v1")
        val DOH_BACKUP_FAILOVER_ENABLED = booleanPreferencesKey("doh_backup_failover_enabled_v1")
        val DOH_BACKUP_PROVIDER = stringPreferencesKey("doh_backup_provider_v1")
        val IDLE_STANDBY_MINUTES = intPreferencesKey("idle_standby_minutes_v1")
        val HTTP_UPSTREAM_POOL_MAX_TOTAL = intPreferencesKey("http_upstream_pool_max_total_v1")
        val HTTP_UPSTREAM_POOL_IDLE_TTL_SEC = intPreferencesKey("http_upstream_pool_idle_ttl_sec_v1")
        val TRUSTED_HOTSPOT_AUTO_HANDSHAKE_ENABLED = booleanPreferencesKey("trusted_hotspot_auto_handshake_enabled_v1")
        val TRUST_RELAYGATE_DIRECT_HOTSPOTS = booleanPreferencesKey("trust_relaygate_direct_hotspots_v1")
        val TRUSTED_HOTSPOTS = stringSetPreferencesKey("trusted_hotspots_v1")
    }

    private val safeDataFlow: Flow<Preferences> = context.gatewayDataStore.data.catch { err ->
        if (err is IOException) {
            emit(emptyPreferences())
        } else {
            throw err
        }
    }

    val configFlow: Flow<GatewayConfig> = safeDataFlow.map { prefs ->
        mapPreferences(prefs)
    }.distinctUntilChanged()

    suspend fun isGatewayDesiredRunning(): Boolean {
        return safeDataFlow.map { it[Keys.GATEWAY_DESIRED_RUNNING] ?: false }.first()
    }

    suspend fun setGatewayDesiredRunning(running: Boolean) {
        context.gatewayDataStore.edit { prefs ->
            prefs[Keys.GATEWAY_DESIRED_RUNNING] = running
        }
    }

    suspend fun updateConfig(transform: (GatewayConfig) -> GatewayConfig): GatewayConfig {
        var committed = GatewayConfig()
        context.gatewayDataStore.edit { prefs ->
            val current = mapPreferences(prefs)
            val updated = transform(current)
            prefs[Keys.HTTP_ENABLED] = updated.httpEnabled
            prefs[Keys.HTTP_PORT] = updated.httpPort.coerceIn(1024, 65535)
            prefs[Keys.SOCKS_ENABLED] = updated.socksEnabled
            prefs[Keys.SOCKS_PORT] = updated.socksPort.coerceIn(1024, 65535)
            prefs[Keys.DNS_ENABLED] = updated.dnsEnabled
            prefs[Keys.DNS_PORT] = updated.dnsPort.coerceIn(1024, 65535)
            prefs[Keys.BIND_ADDRESS] = updated.bindAddress
            prefs[Keys.DOH_PROVIDER] = updated.dohProvider.id
            prefs[Keys.CUSTOM_DOH_URL] = updated.customDohUrl
            val validCustomProviders = updated.customDohProviders.filter {
                ProxySecurityGuard.validateDohEndpointUrl(it.url) == null
            }
            prefs[Keys.CUSTOM_DOH_PROVIDERS] = validCustomProviders.map(::serializeCustomDohProvider).toSet()
            val activeCustomId = updated.activeCustomDohProviderId?.trim()
                ?.takeIf { id -> validCustomProviders.any { it.id == id } }
            if (activeCustomId != null) {
                prefs[Keys.ACTIVE_CUSTOM_DOH_ID] = activeCustomId
            } else {
                prefs.remove(Keys.ACTIVE_CUSTOM_DOH_ID)
            }
            prefs[Keys.PROXY_DNS_VIA_DOH] = updated.proxyDnsViaDoh
            prefs[Keys.REQUIRE_VPN_KILL_SWITCH] = updated.requireVpnKillSwitch
            prefs[Keys.AD_TRACKER_SHIELD] = updated.adTrackerShieldEnabled
            prefs[Keys.CUSTOM_BLOCKED_DOMAINS] = updated.customBlockedDomains
            prefs[Keys.ACCESS_CONTROL_MODE] = updated.accessControlMode.id
            prefs[Keys.ACCESS_RULES] = updated.accessRules.map(::serializeRule).toSet()
            prefs[Keys.DOMAIN_ROUTING_RULES] = updated.domainRoutingRules.map(::serializeDomainRule).toSet()
            // Clear legacy key after migration
            prefs.remove(Keys.LEGACY_BLOCKED_CLIENT_IPS)
            prefs[Keys.AUTH_ENABLED] = updated.authEnabled
            prefs[Keys.AUTH_USERNAME] = updated.authUsername
            val existingAuthCipher = prefs[Keys.AUTH_PASSWORD]
            prefs[Keys.AUTH_PASSWORD] = if (updated.authPassword == current.authPassword && existingAuthCipher != null) {
                existingAuthCipher
            } else {
                AuditCryptoEngine.encryptSecret(updated.authPassword)
            }
            prefs[Keys.THEME_MODE] = updated.themeMode.id
            prefs[Keys.MATERIAL_YOU_ENABLED] = updated.materialYouEnabled
            prefs[Keys.AMOLED_DARK_WHEN_SYSTEM] = updated.amoledDarkWhenSystem
            prefs[Keys.REFRESH_RATE_MODE] = updated.refreshRateMode.id
            prefs[Keys.BACKPRESSURE_BUDGET_MB] = updated.backpressureBudgetMb.coerceIn(1, 16)
            prefs[Keys.QOS_ENABLED] = updated.qosEnabled
            prefs[Keys.THROUGHPUT_PROFILE] = updated.throughputProfile.id
            prefs[Keys.CLIENT_PRIORITIES] = updated.clientPriorities
                .filterValues { it != com.example.model.ClientPriority.NORMAL }
                .map { (ip, priority) -> "${ip.trim()}|${priority.id}" }
                .toSet()
            prefs[Keys.AUTO_NETWORK_SCAN_ENABLED] = updated.autoNetworkScanEnabled
            prefs[Keys.AUDIT_LOGGING_ENABLED] = updated.auditLoggingEnabled
            prefs[Keys.ZERO_CONFIG_ENABLED] = updated.zeroConfigEnabled
            prefs[Keys.WPAD_MDNS_ENABLED] = updated.wpadMdnsEnabled
            prefs[Keys.LOCAL_PROXY_HEALTH_MONITOR_ENABLED] = updated.localProxyHealthMonitorEnabled
            prefs[Keys.LOOPBACK_ISOLATION_ENABLED] = updated.loopbackIsolationEnabled
            prefs[Keys.APP_ROLE] = updated.appRole.id
            prefs[Keys.WIFI_DIRECT_SSID_SUFFIX] = updated.wifiDirectSsidSuffix
                .replace(Regex("[^a-zA-Z0-9_-]"), "")
                .take(14)
                .ifEmpty { GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX }
            val trimmedPass = updated.wifiDirectPassphrase.trim()
            if (trimmedPass.isEmpty()) {
                prefs.remove(Keys.WIFI_DIRECT_PASSPHRASE)
            } else {
                val normalizedPass = trimmedPass.take(63)
                val existingWifiCipher = prefs[Keys.WIFI_DIRECT_PASSPHRASE]
                prefs[Keys.WIFI_DIRECT_PASSPHRASE] = if (normalizedPass == current.wifiDirectPassphrase && existingWifiCipher != null) {
                    existingWifiCipher
                } else {
                    AuditCryptoEngine.encryptSecret(normalizedPass)
                }
            }
            prefs[Keys.BIND_OUTBOUND_TO_VPN] = updated.bindOutboundToVpn
            prefs[Keys.UPSTREAM_VPN_PROXY_ENABLED] = updated.upstreamVpnProxyEnabled
            prefs[Keys.UPSTREAM_VPN_HOST] = updated.upstreamVpnHost.trim()
                .ifEmpty { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST }
            val validUpstreamSocks = updated.upstreamVpnSocksPort?.takeIf { it in 1024..65535 }
            if (validUpstreamSocks != null) {
                prefs[Keys.UPSTREAM_VPN_SOCKS_PORT] = validUpstreamSocks
            } else {
                prefs.remove(Keys.UPSTREAM_VPN_SOCKS_PORT)
            }
            val validUpstreamHttp = updated.upstreamVpnHttpPort?.takeIf { it in 1024..65535 }
            if (validUpstreamHttp != null) {
                prefs[Keys.UPSTREAM_VPN_HTTP_PORT] = validUpstreamHttp
            } else {
                prefs.remove(Keys.UPSTREAM_VPN_HTTP_PORT)
            }
            prefs[Keys.LAST_CLIENT_HOST_IP] = updated.lastClientHostIp.trim()
            prefs[Keys.LAST_CLIENT_HTTP_PORT] = updated.lastClientHttpPort.coerceIn(1024, 65535)
            prefs[Keys.LAST_CLIENT_SOCKS_PORT] = updated.lastClientSocksPort.coerceIn(1024, 65535)
            prefs[Keys.LAST_CLIENT_DNS_PORT] = updated.lastClientDnsPort.coerceIn(1024, 65535)
            val safeClientPorts = updated.clientPortSelection
            prefs[Keys.CLIENT_USE_HTTP_PORT] = safeClientPorts.useHttp
            prefs[Keys.CLIENT_USE_SOCKS_PORT] = safeClientPorts.useSocks
            prefs[Keys.CLIENT_USE_DNS_PORT] = safeClientPorts.useDns
            prefs[Keys.CLIENT_MTU] = updated.clientMtu.coerceIn(
                ClientVpnDataSettings.MIN_MTU,
                ClientVpnDataSettings.MAX_MTU
            )
            prefs[Keys.CLIENT_BYPASS_LAN] = updated.clientBypassLan
            prefs[Keys.CLIENT_BLOCK_IPV6_LEAKS] = updated.clientBlockIpv6Leaks
            prefs[Keys.CLIENT_AUTO_RECONNECT] = updated.clientAutoReconnect
            prefs[Keys.CLIENT_QUIC_FAST_FAILOVER] = updated.clientQuicFastFailover
            prefs[Keys.CLIENT_METERED_DATA_SAVER] = updated.clientMeteredDataSaver
            prefs[Keys.CLIENT_SESSION_DATA_LIMIT_MB] = updated.clientSessionDataLimitMb.coerceAtLeast(0)
            prefs[Keys.CLIENT_SPLIT_TUNNEL_MODE] = updated.clientSplitTunnelMode.id
            prefs[Keys.CLIENT_SPLIT_TUNNEL_PACKAGES] = updated.clientSplitTunnelPackages
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet()
            prefs[Keys.AUTO_TUNING_ENABLED] = updated.autoTuningEnabled
            prefs[Keys.AUTO_TUNING_GOAL] = updated.autoTuningGoal.id
            prefs[Keys.AUTO_TUNE_PROXY_QOS] = updated.autoTuneProxyQos
            prefs[Keys.AUTO_TUNE_CLIENT_VPN] = updated.autoTuneClientVpn
            prefs[Keys.AUTO_TUNE_DOH_PROVIDER] = updated.autoTuneDohProvider
            prefs[Keys.AUTO_TUNE_SAFETY_DISCOVERY] = updated.autoTuneSafetyDiscovery
            val baseline = updated.autoTuningBaselineRaw
            if (baseline.isNullOrBlank()) {
                prefs.remove(Keys.AUTO_TUNING_BASELINE_RAW)
            } else {
                prefs[Keys.AUTO_TUNING_BASELINE_RAW] = baseline
            }
            prefs[Keys.DOH_BACKUP_FAILOVER_ENABLED] = updated.dohBackupFailoverEnabled
            val safeBackupProvider = updated.dohBackupProvider.takeIf { it != DohProvider.CUSTOM } ?: DohProvider.QUAD9
            prefs[Keys.DOH_BACKUP_PROVIDER] = safeBackupProvider.id
            prefs[Keys.IDLE_STANDBY_MINUTES] = updated.idleStandbyMinutes.coerceAtLeast(0)
            prefs[Keys.HTTP_UPSTREAM_POOL_MAX_TOTAL] = updated.httpUpstreamPoolMaxTotal.coerceIn(4, 128)
            prefs[Keys.HTTP_UPSTREAM_POOL_IDLE_TTL_SEC] = updated.httpUpstreamPoolIdleTtlSec.coerceIn(2, 120)
            prefs[Keys.TRUSTED_HOTSPOT_AUTO_HANDSHAKE_ENABLED] = updated.trustedHotspotAutoHandshakeEnabled
            prefs[Keys.TRUST_RELAYGATE_DIRECT_HOTSPOTS] = updated.trustRelayGateDirectHotspots
            prefs[Keys.TRUSTED_HOTSPOTS] = updated.trustedHotspots
                .mapNotNull(::serializeTrustedHotspot)
                .toSet()
            committed = mapPreferences(prefs)
        }
        return committed
    }

    private fun mapPreferences(prefs: Preferences): GatewayConfig {
        val storedRules = prefs[Keys.ACCESS_RULES]?.mapNotNull(::deserializeRule)
        val migratedLegacy = if (storedRules == null) {
            prefs[Keys.LEGACY_BLOCKED_CLIENT_IPS].orEmpty().map { ip ->
                AccessControlRule(
                    address = ip,
                    addressType = AccessAddressType.IP,
                    listType = AccessListType.BLACKLIST,
                    label = ""
                )
            }
        } else {
            storedRules
        }

        val profile = com.example.model.ThroughputProfile.fromId(prefs[Keys.THROUGHPUT_PROFILE])
        val parsedPriorities = prefs[Keys.CLIENT_PRIORITIES]
            .orEmpty()
            .mapNotNull(::deserializeClientPriority)
            .toMap()

        return GatewayConfig(
            httpEnabled = prefs[Keys.HTTP_ENABLED] ?: true,
            httpPort = (prefs[Keys.HTTP_PORT] ?: 8080).coerceIn(1024, 65535),
            socksEnabled = prefs[Keys.SOCKS_ENABLED] ?: true,
            socksPort = (prefs[Keys.SOCKS_PORT] ?: 1080).coerceIn(1024, 65535),
            dnsEnabled = prefs[Keys.DNS_ENABLED] ?: false,
            dnsPort = (prefs[Keys.DNS_PORT] ?: 5353).coerceIn(1024, 65535),
            bindAddress = prefs[Keys.BIND_ADDRESS] ?: "0.0.0.0",
            dohProvider = DohProvider.fromId(prefs[Keys.DOH_PROVIDER]),
            customDohUrl = prefs[Keys.CUSTOM_DOH_URL] ?: "https://dns.nextdns.io/",
            customDohProviders = prefs[Keys.CUSTOM_DOH_PROVIDERS]
                ?.mapNotNull(::deserializeCustomDohProvider)
                ?.sortedBy { it.name.lowercase() }
                ?: emptyList(),
            activeCustomDohProviderId = prefs[Keys.ACTIVE_CUSTOM_DOH_ID]?.takeIf { it.isNotBlank() },
            proxyDnsViaDoh = prefs[Keys.PROXY_DNS_VIA_DOH] ?: false,
            requireVpnKillSwitch = prefs[Keys.REQUIRE_VPN_KILL_SWITCH] ?: false,
            adTrackerShieldEnabled = prefs[Keys.AD_TRACKER_SHIELD] ?: false,
            customBlockedDomains = prefs[Keys.CUSTOM_BLOCKED_DOMAINS] ?: emptySet(),
            accessControlMode = AccessControlMode.fromId(prefs[Keys.ACCESS_CONTROL_MODE]),
            accessRules = migratedLegacy.sortedWith(
                compareBy<AccessControlRule> { it.listType.ordinal }
                    .thenBy { it.addressType.ordinal }
                    .thenBy { it.address }
            ),
            domainRoutingRules = prefs[Keys.DOMAIN_ROUTING_RULES]
                ?.mapNotNull(::deserializeDomainRule)
                ?.sortedWith(compareBy<DomainRoutingRule> { it.action.ordinal }.thenBy { it.pattern })
                ?: emptyList(),
            authEnabled = prefs[Keys.AUTH_ENABLED] ?: false,
            authUsername = prefs[Keys.AUTH_USERNAME] ?: "relay",
            authPassword = decryptAuthPasswordCached(prefs[Keys.AUTH_PASSWORD] ?: ""),
            themeMode = ThemeMode.fromId(prefs[Keys.THEME_MODE]),
            materialYouEnabled = prefs[Keys.MATERIAL_YOU_ENABLED] ?: true,
            amoledDarkWhenSystem = prefs[Keys.AMOLED_DARK_WHEN_SYSTEM] ?: false,
            refreshRateMode = RefreshRateMode.fromId(prefs[Keys.REFRESH_RATE_MODE]),
            backpressureBudgetMb = (prefs[Keys.BACKPRESSURE_BUDGET_MB] ?: profile.defaultBudgetMb).coerceIn(1, 16),
            qosEnabled = prefs[Keys.QOS_ENABLED] ?: false,
            throughputProfile = profile,
            clientPriorities = parsedPriorities,
            autoNetworkScanEnabled = prefs[Keys.AUTO_NETWORK_SCAN_ENABLED] ?: false,
            auditLoggingEnabled = prefs[Keys.AUDIT_LOGGING_ENABLED] ?: false,
            zeroConfigEnabled = prefs[Keys.ZERO_CONFIG_ENABLED] ?: false,
            wpadMdnsEnabled = prefs[Keys.WPAD_MDNS_ENABLED] ?: false,
            localProxyHealthMonitorEnabled = prefs[Keys.LOCAL_PROXY_HEALTH_MONITOR_ENABLED] ?: false,
            loopbackIsolationEnabled = prefs[Keys.LOOPBACK_ISOLATION_ENABLED] ?: false,
            appRole = AppRole.fromId(prefs[Keys.APP_ROLE]),
            wifiDirectSsidSuffix = (prefs[Keys.WIFI_DIRECT_SSID_SUFFIX] ?: GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX)
                .ifBlank { GatewayConfig.DEFAULT_WIFI_DIRECT_SSID_SUFFIX },
            wifiDirectPassphrase = decryptWifiPassphraseCached(prefs[Keys.WIFI_DIRECT_PASSPHRASE] ?: ""),
            bindOutboundToVpn = prefs[Keys.BIND_OUTBOUND_TO_VPN] ?: true,
            upstreamVpnProxyEnabled = prefs[Keys.UPSTREAM_VPN_PROXY_ENABLED] ?: false,
            upstreamVpnHost = (prefs[Keys.UPSTREAM_VPN_HOST] ?: GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST)
                .ifBlank { GatewayConfig.DEFAULT_UPSTREAM_VPN_HOST },
            upstreamVpnSocksPort = prefs[Keys.UPSTREAM_VPN_SOCKS_PORT]?.takeIf { it in 1024..65535 },
            upstreamVpnHttpPort = prefs[Keys.UPSTREAM_VPN_HTTP_PORT]?.takeIf { it in 1024..65535 },
            lastClientHostIp = prefs[Keys.LAST_CLIENT_HOST_IP] ?: "",
            lastClientHttpPort = (prefs[Keys.LAST_CLIENT_HTTP_PORT] ?: GatewayConfig.DEFAULT_HTTP_PORT).coerceIn(1024, 65535),
            lastClientSocksPort = (prefs[Keys.LAST_CLIENT_SOCKS_PORT] ?: GatewayConfig.DEFAULT_SOCKS_PORT).coerceIn(1024, 65535),
            lastClientDnsPort = (prefs[Keys.LAST_CLIENT_DNS_PORT] ?: GatewayConfig.DEFAULT_DNS_PORT).coerceIn(1024, 65535),
            clientUseHttpPort = run {
                val h = prefs[Keys.CLIENT_USE_HTTP_PORT] ?: true
                val s = prefs[Keys.CLIENT_USE_SOCKS_PORT] ?: true
                val d = prefs[Keys.CLIENT_USE_DNS_PORT] ?: true
                if (!h && !s && !d) true else h
            },
            clientUseSocksPort = prefs[Keys.CLIENT_USE_SOCKS_PORT] ?: true,
            clientUseDnsPort = prefs[Keys.CLIENT_USE_DNS_PORT] ?: true,
            clientMtu = (prefs[Keys.CLIENT_MTU] ?: ClientVpnDataSettings.DEFAULT_MTU)
                .coerceIn(ClientVpnDataSettings.MIN_MTU, ClientVpnDataSettings.MAX_MTU),
            clientBypassLan = prefs[Keys.CLIENT_BYPASS_LAN] ?: true,
            clientBlockIpv6Leaks = prefs[Keys.CLIENT_BLOCK_IPV6_LEAKS] ?: true,
            clientAutoReconnect = prefs[Keys.CLIENT_AUTO_RECONNECT] ?: true,
            clientQuicFastFailover = prefs[Keys.CLIENT_QUIC_FAST_FAILOVER] ?: true,
            clientMeteredDataSaver = prefs[Keys.CLIENT_METERED_DATA_SAVER] ?: false,
            clientSessionDataLimitMb = (prefs[Keys.CLIENT_SESSION_DATA_LIMIT_MB] ?: 0).coerceAtLeast(0),
            clientSplitTunnelMode = ClientSplitTunnelMode.fromId(prefs[Keys.CLIENT_SPLIT_TUNNEL_MODE]),
            clientSplitTunnelPackages = prefs[Keys.CLIENT_SPLIT_TUNNEL_PACKAGES].orEmpty(),
            autoTuningEnabled = prefs[Keys.AUTO_TUNING_ENABLED] ?: false,
            autoTuningGoal = AutoTuningGoal.fromId(prefs[Keys.AUTO_TUNING_GOAL]),
            autoTuneProxyQos = prefs[Keys.AUTO_TUNE_PROXY_QOS] ?: true,
            autoTuneClientVpn = prefs[Keys.AUTO_TUNE_CLIENT_VPN] ?: true,
            autoTuneDohProvider = prefs[Keys.AUTO_TUNE_DOH_PROVIDER] ?: true,
            autoTuneSafetyDiscovery = prefs[Keys.AUTO_TUNE_SAFETY_DISCOVERY] ?: true,
            autoTuningBaselineRaw = prefs[Keys.AUTO_TUNING_BASELINE_RAW]?.takeIf { it.isNotBlank() },
            dohBackupFailoverEnabled = prefs[Keys.DOH_BACKUP_FAILOVER_ENABLED] ?: false,
            dohBackupProvider = DohProvider.fromId(prefs[Keys.DOH_BACKUP_PROVIDER])
                .takeIf { it != DohProvider.CUSTOM } ?: DohProvider.QUAD9,
            idleStandbyMinutes = (prefs[Keys.IDLE_STANDBY_MINUTES] ?: 0).coerceAtLeast(0),
            httpUpstreamPoolMaxTotal = (prefs[Keys.HTTP_UPSTREAM_POOL_MAX_TOTAL] ?: 24).coerceIn(4, 128),
            httpUpstreamPoolIdleTtlSec = (prefs[Keys.HTTP_UPSTREAM_POOL_IDLE_TTL_SEC] ?: 20).coerceIn(2, 120),
            trustedHotspotAutoHandshakeEnabled = prefs[Keys.TRUSTED_HOTSPOT_AUTO_HANDSHAKE_ENABLED] ?: false,
            trustRelayGateDirectHotspots = prefs[Keys.TRUST_RELAYGATE_DIRECT_HOTSPOTS] ?: true,
            trustedHotspots = prefs[Keys.TRUSTED_HOTSPOTS]
                ?.mapNotNull(::deserializeTrustedHotspot)
                ?.distinctBy { it.key }
                ?.sortedBy { it.normalizedSsid.lowercase() }
                ?: emptyList()
        )
    }

    private fun deserializeClientPriority(raw: String): Pair<String, com.example.model.ClientPriority>? {
        val parts = raw.split("|", limit = 2)
        if (parts.size != 2) return null
        val ip = parts[0].trim()
        if (ip.isEmpty()) return null
        return ip to com.example.model.ClientPriority.fromId(parts[1])
    }

    private fun serializeRule(rule: AccessControlRule): String {
        val safeLabel = rule.label.replace("|", " ").trim()
        return "${rule.listType.id}|${rule.addressType.id}|${rule.address}|$safeLabel"
    }

    private fun deserializeRule(raw: String): AccessControlRule? {
        val parts = raw.split("|", limit = 4)
        if (parts.size < 3) return null
        val listType = AccessListType.fromId(parts[0])
        val addrType = AccessAddressType.fromId(parts[1])
        val addr = parts[2].trim()
        if (addr.isEmpty()) return null
        val label = parts.getOrNull(3).orEmpty()
        return AccessControlRule(
            address = addr,
            addressType = addrType,
            listType = listType,
            label = label
        )
    }

    private fun serializeDomainRule(rule: DomainRoutingRule): String {
        val safeNote = rule.note.replace("|", " ").trim()
        return "${rule.action.id}|${rule.pattern.lowercase().trim()}|$safeNote"
    }

    private fun deserializeDomainRule(raw: String): DomainRoutingRule? {
        val parts = raw.split("|", limit = 3)
        if (parts.size < 2) return null
        val action = DomainRouteAction.fromId(parts[0])
        val pattern = parts[1].trim().lowercase()
        if (pattern.isEmpty()) return null
        return DomainRoutingRule(
            pattern = pattern,
            action = action,
            note = parts.getOrNull(2).orEmpty()
        )
    }

    private fun serializeCustomDohProvider(entry: CustomDohProviderEntry): String {
        val safeId = entry.id.replace("|", "").trim()
        val safeName = ProxySecurityGuard.sanitizeDohProviderName(entry.name)
        val safeUrl = entry.url.replace("|", "").trim()
        val safeBoot = entry.bootstrapIps.joinToString(",")
        val safeNote = entry.note.replace("|", " ").replace(Regex("[\\r\\n]"), " ").trim().take(80)
        return "$safeId|$safeName|$safeUrl|$safeBoot|$safeNote"
    }

    private fun deserializeCustomDohProvider(raw: String): CustomDohProviderEntry? {
        val parts = raw.split("|", limit = 5)
        if (parts.size < 3) return null
        val id = parts[0].trim()
        val name = ProxySecurityGuard.sanitizeDohProviderName(parts[1])
        val url = parts[2].trim()
        if (id.isEmpty() || name.isEmpty()) return null
        if (ProxySecurityGuard.validateDohEndpointUrl(url) != null) return null
        val bootRaw = parts.getOrNull(3).orEmpty()
        val (bootIps, bootErr) = ProxySecurityGuard.parseAndValidateDohBootstrapIps(bootRaw)
        val safeBoot = if (bootErr == null) bootIps else emptyList()
        val note = parts.getOrNull(4).orEmpty().trim().take(80)
        return CustomDohProviderEntry(
            id = id,
            name = name,
            url = url,
            bootstrapIps = safeBoot,
            note = note
        )
    }

    private fun serializeTrustedHotspot(rule: TrustedHotspotRule): String? {
        val ssid = rule.normalizedSsid.replace("|", " ").replace(Regex("[\\r\\n]"), " ").trim().take(64)
        if (ssid.isEmpty()) return null
        val bssid = rule.normalizedBssid.orEmpty().replace("|", "")
        val preferredIp = rule.preferredHostIp?.trim()?.takeIf { ProxySecurityGuard.isPrivateLanIpv4(it) }.orEmpty()
        val note = rule.note.replace("|", " ").replace(Regex("[\\r\\n]"), " ").trim().take(60)
        return "$ssid|$bssid|$preferredIp|$note"
    }

    private fun deserializeTrustedHotspot(raw: String): TrustedHotspotRule? {
        val parts = raw.split("|", limit = 4)
        if (parts.isEmpty()) return null
        val ssid = parts[0].trim()
        if (ssid.isEmpty()) return null
        val bssid = parts.getOrNull(1)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val preferredIp = parts.getOrNull(2)?.trim()?.takeIf { ProxySecurityGuard.isPrivateLanIpv4(it) }
        val note = parts.getOrNull(3).orEmpty().trim()
        return TrustedHotspotRule(
            ssid = ssid,
            bssid = bssid,
            preferredHostIp = preferredIp,
            note = note
        )
    }
}
