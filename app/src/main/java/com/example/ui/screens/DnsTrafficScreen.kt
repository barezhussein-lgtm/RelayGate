package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.GppGood
import androidx.compose.material.icons.rounded.HistoryEdu
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.audit.AuditCategory
import com.example.data.audit.AuditTrendRange
import com.example.model.DohProvider
import com.example.model.ProtocolType
import com.example.model.TrafficLogEntry
import com.example.model.TrafficStatus
import com.example.network.DnsPacketParser
import com.example.network.ProxySecurityGuard
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.AuditUiState
import com.example.ui.GatewayUiState
import com.example.ui.components.AuditEventRow
import com.example.ui.components.AuditVaultHeaderCard
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.DataVolumeTrendCard
import com.example.ui.components.ProtocolPill
import com.example.ui.components.PurgeAuditConfirmDialog
import com.example.ui.components.SectionHeader
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

private enum class AuditDnsSubTab(val label: String) {
    AUDIT_VAULT("Audit Vault"),
    PRIVATE_DNS("Private DNS")
}

private enum class AuditCategoryFilter(val label: String) {
    ALL("All"),
    CONNECTION("Connections"),
    BLOCKED("Blocked"),
    DNS("DoH DNS"),
    POLICY("Policy")
}

private enum class LogFilter(val label: String) {
    ALL("All"),
    DOH("DoH DNS"),
    HTTPS("HTTPS/HTTP"),
    SOCKS5("SOCKS5"),
    BLOCKED("Blocked")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DnsTrafficScreen(
    uiState: GatewayUiState,
    auditUiState: AuditUiState,
    onSelectDohProvider: (DohProvider) -> Unit,
    onSaveCustomDohUrl: (String) -> Unit = {},
    onOpenDohProviders: () -> Unit = {},
    onShowMessage: (String) -> Unit = {},
    onBenchmarkDoh: () -> Unit,
    onToggleDnsServer: (Boolean) -> Unit = {},
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onToggleAuditLogging: (Boolean) -> Unit = {},
    onRunDohLookup: (domain: String, qType: Int) -> Unit,
    onFlushDnsCache: () -> Unit,
    onClearLogs: () -> Unit,
    onSelectAuditRange: (AuditTrendRange) -> Unit,
    onVerifyAuditChain: () -> Unit,
    onExportAuditCsv: () -> Unit,
    onPurgeAuditVault: () -> Unit,
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    var activeSubTab by rememberSaveable { mutableStateOf(AuditDnsSubTab.AUDIT_VAULT) }
    var domainInput by rememberSaveable { mutableStateOf("cloudflare.com") }
    var customDohInput by rememberSaveable { mutableStateOf(uiState.config.customDohUrl) }
    var selectedRecordType by rememberSaveable { mutableStateOf(DnsPacketParser.TYPE_A) }
    var logFilter by rememberSaveable { mutableStateOf(LogFilter.ALL) }
    var logSearch by rememberSaveable { mutableStateOf("") }

    var auditFilter by rememberSaveable { mutableStateOf(AuditCategoryFilter.ALL) }
    var auditSearch by rememberSaveable { mutableStateOf("") }
    var showPurgeDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(uiState.config.customDohUrl) {
        customDohInput = uiState.config.customDohUrl
    }

    val filteredAuditEvents = remember(auditUiState.events, auditFilter, auditSearch) {
        val query = auditSearch.trim().lowercase()
        auditUiState.events.asSequence()
            .filter { rec ->
                val matchesCategory = when (auditFilter) {
                    AuditCategoryFilter.ALL -> true
                    AuditCategoryFilter.CONNECTION -> rec.category == AuditCategory.CONNECTION
                    AuditCategoryFilter.BLOCKED -> rec.category == AuditCategory.BLOCKED
                    AuditCategoryFilter.DNS -> rec.category == AuditCategory.DNS
                    AuditCategoryFilter.POLICY -> rec.category == AuditCategory.POLICY
                }
                val matchesQuery = query.isEmpty() ||
                    rec.target.lowercase().contains(query) ||
                    rec.clientIp.lowercase().contains(query) ||
                    (rec.clientMac?.lowercase()?.contains(query) == true) ||
                    rec.detail.lowercase().contains(query)
                matchesCategory && matchesQuery
            }
            .take(120)
            .toList()
    }

    val filteredLiveLogs = remember(uiState.telemetry.logs, logFilter, logSearch) {
        val query = logSearch.trim().lowercase()
        uiState.telemetry.logs.asSequence()
            .filter { entry ->
                val matchesType = when (logFilter) {
                    LogFilter.ALL -> true
                    LogFilter.DOH -> entry.protocol == ProtocolType.DOH
                    LogFilter.HTTPS -> entry.protocol == ProtocolType.HTTPS ||
                        entry.protocol == ProtocolType.HTTP ||
                        entry.protocol == ProtocolType.PAC
                    LogFilter.SOCKS5 -> entry.protocol == ProtocolType.SOCKS5
                    LogFilter.BLOCKED -> entry.status == TrafficStatus.BLOCKED
                }
                val matchesQuery = query.isEmpty() ||
                    entry.target.lowercase().contains(query) ||
                    entry.clientIp.lowercase().contains(query) ||
                    entry.detail.lowercase().contains(query)
                matchesType && matchesQuery
            }
            .take(80)
            .toList()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        if (adaptiveSpec.useTwoPaneLayout) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth)
                    .padding(horizontal = adaptiveSpec.horizontalPadding)
            ) {
                Spacer(Modifier.height(10.dp))
                DnsSubTabSwitcher(
                    activeSubTab = activeSubTab,
                    totalAuditEvents = auditUiState.summary.totalEvents,
                    onSelectSubTab = { activeSubTab = it }
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(adaptiveSpec.paneSpacing)
                ) {
                    if (activeSubTab == AuditDnsSubTab.AUDIT_VAULT) {
                        LazyColumn(
                            modifier = Modifier
                                .weight(0.95f)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "dns_audit_header", contentType = "audit_header") {
                                AuditVaultHeaderCard(
                                    summary = auditUiState.summary,
                                    integrityResult = auditUiState.integrityResult,
                                    isVerifying = auditUiState.isVerifying,
                                    auditLoggingEnabled = uiState.config.auditLoggingEnabled,
                                    onToggleAuditLogging = onToggleAuditLogging,
                                    onVerifyChain = onVerifyAuditChain,
                                    onExportCsv = onExportAuditCsv,
                                    onRequestPurge = { showPurgeDialog = true }
                                )
                            }
                            item(key = "dns_volume_trends", contentType = "volume_trends") {
                                SectionHeader(title = stringResource(R.string.section_volume_trends))
                                Spacer(Modifier.height(4.dp))
                                DataVolumeTrendCard(
                                    range = auditUiState.selectedRange,
                                    points = auditUiState.volumeTrends,
                                    onSelectRange = onSelectAuditRange
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1.05f)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "dns_audit_filters", contentType = "audit_filters") {
                                DnsAuditSearchAndFilters(
                                    shownCount = filteredAuditEvents.size,
                                    auditSearch = auditSearch,
                                    onAuditSearchChange = { auditSearch = it },
                                    auditFilter = auditFilter,
                                    onAuditFilterChange = { auditFilter = it }
                                )
                            }
                            if (filteredAuditEvents.isEmpty()) {
                                item(key = "dns_audit_empty", contentType = "empty_state") {
                                    DnsEmptyAuditCard(
                                        auditLoggingEnabled = uiState.config.auditLoggingEnabled,
                                        totalEvents = auditUiState.summary.totalEvents
                                    )
                                }
                            } else {
                                items(
                                    items = filteredAuditEvents,
                                    key = { it.id },
                                    contentType = { "audit_row" }
                                ) { record ->
                                    AuditEventRow(record = record)
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(0.95f)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "dns_privacy_card", contentType = "dns_privacy") {
                                DnsPrivacyCard(
                                    dnsEnabled = uiState.config.dnsEnabled,
                                    dnsPort = uiState.config.dnsPort,
                                    proxyDnsViaDoh = uiState.config.proxyDnsViaDoh,
                                    adTrackerShieldEnabled = uiState.config.adTrackerShieldEnabled,
                                    privacyShieldBlockedCount = uiState.telemetry.privacyShieldBlockedCount,
                                    onToggleDnsServer = onToggleDnsServer,
                                    onToggleForceDoh = onToggleForceDoh,
                                    onToggleAdShield = onToggleAdShield
                                )
                            }
                            item(key = "dns_doh_providers", contentType = "doh_providers") {
                                DnsDohProviderSection(
                                    uiState = uiState,
                                    customDohInput = customDohInput,
                                    onCustomDohChange = { customDohInput = it },
                                    onSelectDohProvider = onSelectDohProvider,
                                    onSaveCustomDohUrl = onSaveCustomDohUrl,
                                    onOpenDohProviders = onOpenDohProviders,
                                    onBenchmarkDoh = onBenchmarkDoh,
                                    onShowMessage = onShowMessage
                                )
                            }
                            item(key = "dns_doh_lookup", contentType = "doh_lookup") {
                                DnsDohLookupCard(
                                    uiState = uiState,
                                    domainInput = domainInput,
                                    onDomainInputChange = { domainInput = it },
                                    selectedRecordType = selectedRecordType,
                                    onSelectRecordType = { selectedRecordType = it },
                                    onRunDohLookup = onRunDohLookup,
                                    onFlushDnsCache = onFlushDnsCache
                                )
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .weight(1.05f)
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            item(key = "dns_live_filters", contentType = "live_filters") {
                                DnsLiveStreamHeaderAndFilters(
                                    logSearch = logSearch,
                                    onLogSearchChange = { logSearch = it },
                                    logFilter = logFilter,
                                    onLogFilterChange = { logFilter = it },
                                    onClearLogs = onClearLogs
                                )
                            }
                            if (filteredLiveLogs.isEmpty()) {
                                item(key = "dns_live_empty", contentType = "empty_state") {
                                    DnsEmptyLiveLogsCard()
                                }
                            } else {
                                items(
                                    items = filteredLiveLogs,
                                    key = { it.id },
                                    contentType = { "traffic_log_row" }
                                ) { entry ->
                                    TrafficLogRow(entry = entry)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = adaptiveSpec.maxContentWidth),
                contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "dns_subtab_switcher", contentType = "subtabs") {
                    DnsSubTabSwitcher(
                        activeSubTab = activeSubTab,
                        totalAuditEvents = auditUiState.summary.totalEvents,
                        onSelectSubTab = { activeSubTab = it }
                    )
                }

                if (activeSubTab == AuditDnsSubTab.AUDIT_VAULT) {
                    item(key = "dns_audit_header", contentType = "audit_header") {
                        AuditVaultHeaderCard(
                            summary = auditUiState.summary,
                            integrityResult = auditUiState.integrityResult,
                            isVerifying = auditUiState.isVerifying,
                            auditLoggingEnabled = uiState.config.auditLoggingEnabled,
                            onToggleAuditLogging = onToggleAuditLogging,
                            onVerifyChain = onVerifyAuditChain,
                            onExportCsv = onExportAuditCsv,
                            onRequestPurge = { showPurgeDialog = true }
                        )
                    }
                    item(key = "dns_volume_trends", contentType = "volume_trends") {
                        SectionHeader(title = stringResource(R.string.section_volume_trends))
                        Spacer(Modifier.height(4.dp))
                        DataVolumeTrendCard(
                            range = auditUiState.selectedRange,
                            points = auditUiState.volumeTrends,
                            onSelectRange = onSelectAuditRange
                        )
                    }
                    item(key = "dns_audit_filters", contentType = "audit_filters") {
                        DnsAuditSearchAndFilters(
                            shownCount = filteredAuditEvents.size,
                            auditSearch = auditSearch,
                            onAuditSearchChange = { auditSearch = it },
                            auditFilter = auditFilter,
                            onAuditFilterChange = { auditFilter = it }
                        )
                    }
                    if (filteredAuditEvents.isEmpty()) {
                        item(key = "dns_audit_empty", contentType = "empty_state") {
                            DnsEmptyAuditCard(
                                auditLoggingEnabled = uiState.config.auditLoggingEnabled,
                                totalEvents = auditUiState.summary.totalEvents
                            )
                        }
                    } else {
                        items(
                            items = filteredAuditEvents,
                            key = { it.id },
                            contentType = { "audit_row" }
                        ) { record ->
                            AuditEventRow(record = record)
                        }
                    }
                } else {
                    item(key = "dns_privacy_card", contentType = "dns_privacy") {
                        DnsPrivacyCard(
                            dnsEnabled = uiState.config.dnsEnabled,
                            dnsPort = uiState.config.dnsPort,
                            proxyDnsViaDoh = uiState.config.proxyDnsViaDoh,
                            adTrackerShieldEnabled = uiState.config.adTrackerShieldEnabled,
                            privacyShieldBlockedCount = uiState.telemetry.privacyShieldBlockedCount,
                            onToggleDnsServer = onToggleDnsServer,
                            onToggleForceDoh = onToggleForceDoh,
                            onToggleAdShield = onToggleAdShield
                        )
                    }
                    item(key = "dns_doh_providers", contentType = "doh_providers") {
                        DnsDohProviderSection(
                            uiState = uiState,
                            customDohInput = customDohInput,
                            onCustomDohChange = { customDohInput = it },
                            onSelectDohProvider = onSelectDohProvider,
                            onSaveCustomDohUrl = onSaveCustomDohUrl,
                            onOpenDohProviders = onOpenDohProviders,
                            onBenchmarkDoh = onBenchmarkDoh,
                            onShowMessage = onShowMessage
                        )
                    }
                    item(key = "dns_doh_lookup", contentType = "doh_lookup") {
                        DnsDohLookupCard(
                            uiState = uiState,
                            domainInput = domainInput,
                            onDomainInputChange = { domainInput = it },
                            selectedRecordType = selectedRecordType,
                            onSelectRecordType = { selectedRecordType = it },
                            onRunDohLookup = onRunDohLookup,
                            onFlushDnsCache = onFlushDnsCache
                        )
                    }
                    item(key = "dns_live_filters", contentType = "live_filters") {
                        DnsLiveStreamHeaderAndFilters(
                            logSearch = logSearch,
                            onLogSearchChange = { logSearch = it },
                            logFilter = logFilter,
                            onLogFilterChange = { logFilter = it },
                            onClearLogs = onClearLogs
                        )
                    }
                    if (filteredLiveLogs.isEmpty()) {
                        item(key = "dns_live_empty", contentType = "empty_state") {
                            DnsEmptyLiveLogsCard()
                        }
                    } else {
                        items(
                            items = filteredLiveLogs,
                            key = { it.id },
                            contentType = { "traffic_log_row" }
                        ) { entry ->
                            TrafficLogRow(entry = entry)
                        }
                    }
                }

                item(key = "dns_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
            }
        }
    }

    if (showPurgeDialog) {
        PurgeAuditConfirmDialog(
            eventCount = auditUiState.summary.totalEvents,
            onConfirm = {
                showPurgeDialog = false
                onPurgeAuditVault()
            },
            onDismiss = { showPurgeDialog = false }
        )
    }
}

@Composable
private fun DnsSubTabSwitcher(
    activeSubTab: AuditDnsSubTab,
    totalAuditEvents: Int,
    onSelectSubTab: (AuditDnsSubTab) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        CompactChoiceChip(
            label = "Audit Vault ($totalAuditEvents)",
            selected = activeSubTab == AuditDnsSubTab.AUDIT_VAULT,
            onClick = { onSelectSubTab(AuditDnsSubTab.AUDIT_VAULT) },
            leadingIcon = Icons.Rounded.HistoryEdu,
            modifier = Modifier
                .weight(1f)
                .testTag("subtab_audit_vault")
        )
        CompactChoiceChip(
            label = "Private DNS",
            selected = activeSubTab == AuditDnsSubTab.PRIVATE_DNS,
            onClick = { onSelectSubTab(AuditDnsSubTab.PRIVATE_DNS) },
            leadingIcon = Icons.Rounded.Dns,
            modifier = Modifier
                .weight(1f)
                .testTag("subtab_private_dns")
        )
    }
}

@Composable
private fun DnsAuditSearchAndFilters(
    shownCount: Int,
    auditSearch: String,
    onAuditSearchChange: (String) -> Unit,
    auditFilter: AuditCategoryFilter,
    onAuditFilterChange: (AuditCategoryFilter) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Persisted Audit Trail",
            trailing = {
                ProtocolPill(
                    label = "$shownCount SHOWN",
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = auditSearch,
            onValueChange = onAuditSearchChange,
            placeholder = { Text("Search by IP, MAC, host, or block reason…") },
            singleLine = true,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("audit_search_input")
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(AuditCategoryFilter.entries, key = { it.name }, contentType = { "audit_filter" }) { filter ->
                FilterChip(
                    selected = auditFilter == filter,
                    onClick = { onAuditFilterChange(filter) },
                    label = { Text(filter.label) },
                    modifier = Modifier.testTag("audit_filter_${filter.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun DnsEmptyAuditCard(
    auditLoggingEnabled: Boolean,
    totalEvents: Int
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = "No audit records yet",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = when {
                    !auditLoggingEnabled && totalEvents == 0 ->
                        "Encrypted Audit Vault logging is OFF by default in Lean Proxy Mode (zero disk I/O). Flip the switch above to record AES-256-GCM connection & DNS audit logs."
                    totalEvents == 0 ->
                        "Local audit vault is ready. Start the gateway, route client connections, or update access policies to record AES-256-GCM encrypted audit entries here."
                    else ->
                        "No audit records match your current filter or search query."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DnsPrivacyCard(
    dnsEnabled: Boolean,
    dnsPort: Int,
    proxyDnsViaDoh: Boolean,
    adTrackerShieldEnabled: Boolean,
    privacyShieldBlockedCount: Long,
    onToggleDnsServer: (Boolean) -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (proxyDnsViaDoh) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Local Private DNS Server Relay Toggle (OFF by default)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Dns,
                    contentDescription = "Local Private DNS Server",
                    tint = if (dnsEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Private DNS (DoH) Relay (:$dnsPort)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (dnsEnabled) {
                            "ON • Serves encrypted DoH lookups on UDP/TCP port $dnsPort."
                        } else {
                            "OFF by default • Core HTTP/HTTPS & SOCKS5 proxy run without local DNS server."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = dnsEnabled,
                    onCheckedChange = onToggleDnsServer,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("dns_tab_dns_server_switch")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.EnhancedEncryption,
                    contentDescription = "Force DNS-over-HTTPS status",
                    tint = if (proxyDnsViaDoh) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Force DoH for All Clients",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (proxyDnsViaDoh) {
                            "Strict: Encrypts DNS via HTTP/2 DoH before routing & blocks plaintext :53."
                        } else {
                            "Off: Proxy uses standard OS/system DNS resolution."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = proxyDnsViaDoh,
                    onCheckedChange = onToggleForceDoh,
                    modifier = Modifier.testTag("dns_tab_force_doh_switch")
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.GppGood,
                    contentDescription = "Ad and Tracker Privacy Shield",
                    tint = if (adTrackerShieldEnabled) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Ad & Tracker Privacy Shield",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Filters ad & telemetry domains across DoH, HTTPS & SOCKS5 ($privacyShieldBlockedCount blocked).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = adTrackerShieldEnabled,
                    onCheckedChange = onToggleAdShield,
                    modifier = Modifier.testTag("dns_tab_ad_shield_switch")
                )
            }
        }
    }
}

@Composable
private fun DnsDohProviderSection(
    uiState: GatewayUiState,
    customDohInput: String,
    onCustomDohChange: (String) -> Unit,
    onSelectDohProvider: (DohProvider) -> Unit,
    onSaveCustomDohUrl: (String) -> Unit,
    onOpenDohProviders: () -> Unit,
    onBenchmarkDoh: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_doh_resolver),
            trailing = {
                FilledTonalButton(
                    onClick = onBenchmarkDoh,
                    enabled = !uiState.benchmarkLoading,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag("benchmark_doh_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    if (uiState.benchmarkLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Testing…", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Find Fastest", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DohProvider.entries, key = { it.id }, contentType = { "doh_chip" }) { provider ->
                val bench = uiState.benchmarkResults[provider]
                val chipText = buildString {
                    append(provider.displayName)
                    if (bench != null) {
                        if (bench.success && bench.latencyMs != null) {
                            append(" • ${bench.latencyMs}ms")
                        } else {
                            append(" • err")
                        }
                    }
                }
                FilterChip(
                    selected = uiState.config.dohProvider == provider,
                    onClick = { onSelectDohProvider(provider) },
                    label = { Text(chipText) },
                    modifier = Modifier.testTag("doh_provider_${provider.id}")
                )
            }
        }
        if (uiState.config.dohProvider == DohProvider.CUSTOM) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customDohInput,
                    onValueChange = onCustomDohChange,
                    label = { Text("Custom DoH HTTPS URL") },
                    placeholder = { Text("https://dns.nextdns.io/your-id") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("dns_tab_custom_doh_input")
                )
                Button(
                    onClick = {
                        val trimmed = customDohInput.trim()
                        val err = ProxySecurityGuard.validateDohEndpointUrl(trimmed)
                        if (err == null) {
                            onSaveCustomDohUrl(trimmed)
                            onShowMessage("Custom DoH endpoint saved")
                        } else {
                            onShowMessage(err)
                        }
                    },
                    modifier = Modifier
                        .heightIn(min = 52.dp)
                        .testTag("dns_tab_save_custom_doh_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Save")
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Active: ${uiState.config.effectiveDohDisplayName()}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "HTTP/2 Pooled: ${uiState.config.effectiveDohUrl()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OutlinedButton(
                onClick = onOpenDohProviders,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("dns_tab_manage_doh_button"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(stringResource(R.string.action_manage_doh_providers))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DnsDohLookupCard(
    uiState: GatewayUiState,
    domainInput: String,
    onDomainInputChange: (String) -> Unit,
    selectedRecordType: Int,
    onSelectRecordType: (Int) -> Unit,
    onRunDohLookup: (String, Int) -> Unit,
    onFlushDnsCache: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Live DoH Resolver Test",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${uiState.telemetry.dnsCacheEntries} cached • ${uiState.telemetry.dnsQueriesTotal} queries • serve-stale on",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onFlushDnsCache,
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag("flush_dns_cache_button"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("Flush", style = MaterialTheme.typography.labelLarge)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = domainInput,
                    onValueChange = onDomainInputChange,
                    singleLine = true,
                    label = { Text("Domain (e.g. cloudflare.com)") },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("doh_lookup_input")
                )
                Button(
                    onClick = { onRunDohLookup(domainInput, selectedRecordType) },
                    enabled = !uiState.lookupLoading && domainInput.isNotBlank(),
                    modifier = Modifier
                        .height(54.dp)
                        .testTag("doh_lookup_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (uiState.lookupLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Resolve via DoH",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    DnsPacketParser.TYPE_A to "A (IPv4)",
                    DnsPacketParser.TYPE_AAAA to "AAAA (IPv6)",
                    DnsPacketParser.TYPE_TXT to "TXT"
                ).forEach { (type, label) ->
                    FilterChip(
                        selected = selectedRecordType == type,
                        onClick = { onSelectRecordType(type) },
                        label = { Text(label) }
                    )
                }
            }

            uiState.lastLookupResult?.let { res ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(
                        1.dp,
                        if (res.success) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${res.domain} (${res.recordType})",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (res.success) "${res.latencyMs} ms" else "FAILED",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (res.success) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                        Text(
                            text = if (res.success) {
                                res.answers.joinToString("\n")
                            } else {
                                res.errorMessage ?: "Resolution failed"
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DnsLiveStreamHeaderAndFilters(
    logSearch: String,
    onLogSearchChange: (String) -> Unit,
    logFilter: LogFilter,
    onLogFilterChange: (LogFilter) -> Unit,
    onClearLogs: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_traffic_feed),
            trailing = {
                IconButton(
                    onClick = onClearLogs,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("clear_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = stringResource(R.string.cd_clear_logs),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )
        OutlinedTextField(
            value = logSearch,
            onValueChange = onLogSearchChange,
            placeholder = { Text("Filter live stream by domain, IP, or status…") },
            singleLine = true,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("log_search_input")
        )
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LogFilter.entries, key = { it.name }, contentType = { "log_filter" }) { filter ->
                FilterChip(
                    selected = logFilter == filter,
                    onClick = { onLogFilterChange(filter) },
                    label = { Text(filter.label) },
                    modifier = Modifier.testTag("log_filter_${filter.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun DnsEmptyLiveLogsCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Shield,
                contentDescription = "No traffic logged yet",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "No matching live session events yet. Start the gateway or run Diagnostics to inspect live HTTPS, SOCKS5, and encrypted DoH resolutions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrafficLogRow(entry: TrafficLogEntry) {
    val (statusBg, statusFg) = when (entry.status) {
        TrafficStatus.TUNNELED, TrafficStatus.RESOLVED ->
            MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        TrafficStatus.CACHED ->
            MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        TrafficStatus.BLOCKED ->
            RelayTheme.semanticColors.warningContainer to RelayTheme.semanticColors.onWarningContainer
        TrafficStatus.ERROR ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ProtocolPill(
                    label = entry.protocol.badge,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
                ProtocolPill(
                    label = entry.status.label,
                    containerColor = statusBg,
                    contentColor = statusFg
                )
                Text(
                    text = buildString {
                        append(formatTimestamp(entry.timestampMillis))
                        entry.latencyMs?.let { append(" • ${it}ms") }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
            Text(
                text = entry.target,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${entry.clientIp}  ->  ${entry.detail}",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
