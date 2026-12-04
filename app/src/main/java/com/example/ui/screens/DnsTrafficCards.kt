package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DohProvider
import com.example.model.TrafficLogEntry
import com.example.model.TrafficStatus
import com.example.network.DnsPacketParser
import com.example.network.ProxySecurityGuard
import com.example.ui.GatewayUiState
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.RelayInsetWell
import com.example.ui.components.RelaySegmentedBar
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedBarOption
import com.example.ui.components.TonalIconBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.RelayTheme
import com.example.ui.theme.tabularMono
import com.example.ui.theme.tabularNumbers

internal enum class AuditDnsSubTab(val label: String) {
    AUDIT_VAULT("Audit Vault"),
    PRIVATE_DNS("Private DNS")
}

internal enum class AuditCategoryFilter(val label: String) {
    ALL("All"),
    CONNECTION("Connections"),
    BLOCKED("Blocked"),
    DNS("DoH DNS"),
    POLICY("Policy")
}

internal enum class LogFilter(val label: String) {
    ALL("All"),
    DOH("DoH DNS"),
    HTTPS("HTTPS/HTTP"),
    SOCKS5("SOCKS5"),
    BLOCKED("Blocked")
}

@Composable
internal fun DnsSubTabSwitcher(
    activeSubTab: AuditDnsSubTab,
    totalAuditEvents: Int,
    onSelectSubTab: (AuditDnsSubTab) -> Unit
) {
    val options = remember(totalAuditEvents) {
        listOf(
            SegmentedBarOption(
                value = AuditDnsSubTab.AUDIT_VAULT,
                label = "Audit ($totalAuditEvents)",
                icon = Icons.Rounded.HistoryEdu,
                testTag = "subtab_audit_vault"
            ),
            SegmentedBarOption(
                value = AuditDnsSubTab.PRIVATE_DNS,
                label = "Private DNS",
                icon = Icons.Rounded.Dns,
                testTag = "subtab_private_dns"
            )
        )
    }
    RelaySegmentedBar(
        options = options,
        selected = activeSubTab,
        onSelect = onSelectSubTab
    )
}

@Composable
internal fun DnsAuditSearchAndFilters(
    shownCount: Int,
    auditSearch: String,
    onAuditSearchChange: (String) -> Unit,
    auditFilter: AuditCategoryFilter,
    onAuditFilterChange: (AuditCategoryFilter) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = "Persisted Audit Trail",
            accentColor = MaterialTheme.colorScheme.primary,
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
            shape = RoundedCornerShape(14.dp),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (auditSearch.isNotEmpty()) {
                    IconButton(onClick = { onAuditSearchChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear audit search",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            textStyle = MaterialTheme.typography.bodySmall.tabularMono(),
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
internal fun DnsEmptyAuditCard(
    auditLoggingEnabled: Boolean,
    totalEvents: Int
) {
    val (title, subtitle) = when {
        !auditLoggingEnabled && totalEvents == 0 ->
            "Audit Vault in Lean Mode" to "Encrypted Audit Vault logging is OFF by default (zero disk I/O). Enable the switch above to record AES-256-GCM connection & DNS audit logs."
        totalEvents == 0 ->
            "Local Audit Vault Ready" to "Start the gateway, route client connections, or update access policies to record AES-256-GCM encrypted audit entries here."
        else ->
            "No Matching Audit Records" to "No audit records match your current filter or search query."
    }
    EmptyStatePanel(
        icon = Icons.Rounded.Shield,
        title = title,
        subtitle = subtitle,
        iconTint = MaterialTheme.colorScheme.secondary,
        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    )
}

@Composable
internal fun DnsPrivacyCard(
    dnsEnabled: Boolean,
    dnsPort: Int,
    proxyDnsViaDoh: Boolean,
    adTrackerShieldEnabled: Boolean,
    privacyShieldBlockedCount: Long,
    onToggleDnsServer: (Boolean) -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    RelayCardSurface(
        accentBorderColor = if (proxyDnsViaDoh) {
            MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
        } else {
            null
        }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 1. Local Private DNS Server Relay Toggle (OFF by default)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.Dns,
                    contentDescription = "Local Private DNS Server",
                    containerColor = if (dnsEnabled) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (dnsEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Private DNS (DoH) Relay (:$dnsPort)",
                        style = MaterialTheme.typography.titleSmall.tabularNumbers(),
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

            HorizontalDivider(color = dividerColor)

            // 2. Force DoH Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.EnhancedEncryption,
                    contentDescription = "Force DNS-over-HTTPS status",
                    containerColor = if (proxyDnsViaDoh) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (proxyDnsViaDoh) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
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
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("dns_tab_force_doh_switch")
                )
            }

            HorizontalDivider(color = dividerColor)

            // 3. Ad & Tracker Privacy Shield
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.GppGood,
                    contentDescription = "Ad and Tracker Privacy Shield",
                    containerColor = if (adTrackerShieldEnabled) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (adTrackerShieldEnabled) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Ad & Tracker Privacy Shield",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Filters ad & telemetry domains across DoH, HTTPS & SOCKS5 ($privacyShieldBlockedCount blocked).",
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = adTrackerShieldEnabled,
                    onCheckedChange = onToggleAdShield,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("dns_tab_ad_shield_switch")
                )
            }
        }
    }
}

@Composable
internal fun DnsDohProviderSection(
    uiState: GatewayUiState,
    customDohInput: String,
    onCustomDohChange: (String) -> Unit,
    onSelectDohProvider: (DohProvider) -> Unit,
    onSaveCustomDohUrl: (String) -> Unit,
    onOpenDohProviders: () -> Unit,
    onBenchmarkDoh: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    RelayCardSurface {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionHeader(
                title = stringResource(R.string.section_doh_resolver),
                accentColor = MaterialTheme.colorScheme.secondary,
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
                        shape = RoundedCornerShape(14.dp),
                        textStyle = MaterialTheme.typography.bodySmall.tabularMono(),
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
            RelayInsetWell(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                            style = MaterialTheme.typography.labelSmall.tabularMono(),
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
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DnsDohLookupCard(
    uiState: GatewayUiState,
    domainInput: String,
    onDomainInputChange: (String) -> Unit,
    selectedRecordType: Int,
    onSelectRecordType: (Int) -> Unit,
    onRunDohLookup: (String, Int) -> Unit,
    onFlushDnsCache: () -> Unit
) {
    RelayCardSurface {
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
                        style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = onFlushDnsCache,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("flush_dns_cache_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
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
                    shape = RoundedCornerShape(14.dp),
                    label = { Text("Domain (e.g. cloudflare.com)") },
                    textStyle = MaterialTheme.typography.bodyMedium.tabularMono(),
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
                RelayInsetWell(
                    shape = RoundedCornerShape(12.dp),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    borderColor = if (res.success) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                    }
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
                                style = MaterialTheme.typography.titleSmall.tabularMono(),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (res.success) "${res.latencyMs} ms" else "FAILED",
                                style = MaterialTheme.typography.labelSmall.tabularMono(),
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
                            style = MaterialTheme.typography.bodySmall.tabularMono(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DnsLiveStreamHeaderAndFilters(
    logSearch: String,
    onLogSearchChange: (String) -> Unit,
    logFilter: LogFilter,
    onLogFilterChange: (LogFilter) -> Unit,
    onClearLogs: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(
            title = stringResource(R.string.section_traffic_feed),
            accentColor = MaterialTheme.colorScheme.primary,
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
            shape = RoundedCornerShape(14.dp),
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = {
                if (logSearch.isNotEmpty()) {
                    IconButton(onClick = { onLogSearchChange("") }) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear traffic filter",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            textStyle = MaterialTheme.typography.bodySmall.tabularMono(),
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
internal fun DnsEmptyLiveLogsCard() {
    EmptyStatePanel(
        icon = Icons.Rounded.Shield,
        title = "No Live Session Events",
        subtitle = "Start the gateway or run Diagnostics to inspect live HTTPS, SOCKS5, and encrypted DoH resolutions.",
        iconTint = MaterialTheme.colorScheme.primary,
        iconContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrafficLogRow(entry: TrafficLogEntry) {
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

    RelayCardSurface(
        shape = RoundedCornerShape(14.dp),
        accentBorderColor = if (entry.status == TrafficStatus.ERROR) {
            MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        } else {
            null
        }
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
                    style = MaterialTheme.typography.labelSmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
            }
            Text(
                text = entry.target,
                style = MaterialTheme.typography.bodyMedium.tabularMono(FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${entry.clientIp}  ->  ${entry.detail}",
                style = MaterialTheme.typography.bodySmall.tabularMono(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
