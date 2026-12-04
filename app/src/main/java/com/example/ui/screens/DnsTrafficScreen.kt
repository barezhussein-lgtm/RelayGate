package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.audit.AuditCategory
import com.example.data.audit.AuditTrendRange
import com.example.model.DohProvider
import com.example.model.ProtocolType
import com.example.model.TrafficStatus
import com.example.network.DnsPacketParser
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.AuditUiState
import com.example.ui.GatewayUiState
import com.example.ui.components.AuditEventRow
import com.example.ui.components.AuditVaultHeaderCard
import com.example.ui.components.DataVolumeTrendCard
import com.example.ui.components.PurgeAuditConfirmDialog
import com.example.ui.components.SectionHeader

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
                                SectionHeader(
                                    title = stringResource(R.string.section_volume_trends),
                                    accentColor = MaterialTheme.colorScheme.secondary
                                )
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
                        SectionHeader(
                            title = stringResource(R.string.section_volume_trends),
                            accentColor = MaterialTheme.colorScheme.secondary
                        )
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
