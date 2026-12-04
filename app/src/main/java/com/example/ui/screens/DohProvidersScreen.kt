package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.EnhancedEncryption
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CustomDohBenchmarkItem
import com.example.model.CustomDohProviderEntry
import com.example.model.DohBenchmarkItem
import com.example.model.DohProvider
import com.example.model.GatewayConfig
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.DnsStatsSummary
import com.example.ui.DohDiagnosticState
import com.example.ui.components.AddCustomDohProviderDialog
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.MetricTile
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge
import com.example.ui.theme.tabularMono
import com.example.ui.theme.tabularNumbers

enum class DohProviderFilter(val id: String, val label: String) {
    ALL("all", "All"),
    NO_LOG("no_log", "No-Log"),
    MALWARE("malware", "Malware Block"),
    AD_BLOCK("ad_block", "Ad Block"),
    CUSTOM("custom", "Custom")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DohProvidersScreen(
    config: GatewayConfig,
    diagnostics: DohDiagnosticState = DohDiagnosticState(),
    dnsStats: DnsStatsSummary = DnsStatsSummary(),
    onNavigateBack: () -> Unit,
    onSelectBuiltInProvider: (DohProvider) -> Unit,
    onSelectCustomProvider: (String) -> Unit,
    onAddCustomProvider: (
        name: String,
        url: String,
        bootstrapIps: String,
        note: String,
        activateImmediately: Boolean
    ) -> String?,
    onRemoveCustomProvider: (String) -> Unit,
    onBenchmarkAll: () -> Unit,
    onTestEndpoint: (url: String, name: String, bootstrapIps: String) -> Unit,
    onClearEndpointTest: () -> Unit,
    onToggleForceDoh: (Boolean) -> Unit,
    onToggleAdShield: (Boolean) -> Unit,
    onFlushDnsCache: () -> Unit,
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    var selectedFilter by rememberSaveable { mutableStateOf(DohProviderFilter.ALL) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }

    val cfg = config
    val activeProviderName = remember(cfg.dohProvider, cfg.customDohUrl, cfg.customDohProviders) {
        cfg.effectiveDohDisplayName()
    }
    val activeProviderUrl = remember(cfg.dohProvider, cfg.customDohUrl, cfg.customDohProviders) {
        cfg.effectiveDohUrl()
    }
    val activeCustomId = remember(cfg.dohProvider, cfg.customDohUrl, cfg.customDohProviders) {
        cfg.activeCustomDohProvider()?.id
    }

    val filteredBuiltIn = remember(selectedFilter) {
        when (selectedFilter) {
            DohProviderFilter.ALL -> DohProvider.builtInPresets
            DohProviderFilter.NO_LOG -> DohProvider.builtInPresets.filter { it.noLogging }
            DohProviderFilter.MALWARE -> DohProvider.builtInPresets.filter { it.blocksMalware }
            DohProviderFilter.AD_BLOCK -> DohProvider.builtInPresets.filter { it.blocksAds }
            DohProviderFilter.CUSTOM -> emptyList()
        }
    }
    val builtInPairs = remember(filteredBuiltIn, adaptiveSpec.cardColumns) {
        if (adaptiveSpec.cardColumns >= 2) filteredBuiltIn.chunked(2) else emptyList()
    }
    val customPairs = remember(cfg.customDohProviders, adaptiveSpec.cardColumns) {
        if (adaptiveSpec.cardColumns >= 2) cfg.customDohProviders.chunked(2) else emptyList()
    }

    val showCustomSection = selectedFilter == DohProviderFilter.ALL || selectedFilter == DohProviderFilter.CUSTOM

    val colorScheme = MaterialTheme.colorScheme
    val heroGradient = remember(colorScheme) {
        Brush.linearGradient(
            colors = listOf(
                colorScheme.primaryContainer.copy(alpha = 0.45f),
                colorScheme.surfaceContainer,
                colorScheme.secondaryContainer.copy(alpha = 0.28f)
            )
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = adaptiveSpec.maxContentWidth)
                .testTag("doh_providers_screen_list"),
            contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top Navigation Header Row
            item(key = "doh_header", contentType = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("doh_manager_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.cd_doh_manager_back),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.doh_manager_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.doh_manager_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Active Encrypted Resolver Hero Card
            item(key = "doh_hero_card", contentType = "hero") {
                RelayCardSurface(
                    modifier = Modifier.testTag("doh_active_hero_card"),
                    shape = MaterialTheme.shapes.large,
                    accentBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(heroGradient)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                TonalIconBadge(
                                    icon = Icons.Rounded.EnhancedEncryption,
                                    contentDescription = null,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    iconTint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "ACTIVE ENCRYPTED RESOLVER",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            ProtocolPill(
                                label = if (cfg.proxyDnsViaDoh) "STRICT DOH" else "OPTIONAL",
                                containerColor = if (cfg.proxyDnsViaDoh) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                contentColor = if (cfg.proxyDnsViaDoh) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = activeProviderName,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = activeProviderUrl,
                                style = MaterialTheme.typography.bodySmall.tabularMono(),
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MetricTile(
                                label = "DNS CACHE",
                                value = "${dnsStats.dnsCacheEntries}",
                                accentColor = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            MetricTile(
                                label = "AVG LATENCY",
                                value = if (dnsStats.avgDnsLatencyMs > 0L) "${dnsStats.avgDnsLatencyMs} ms" else "—",
                                accentColor = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CompactChoiceChip(
                                label = if (cfg.proxyDnsViaDoh) "Force DoH: ON" else "Force DoH: OFF",
                                selected = cfg.proxyDnsViaDoh,
                                onClick = { onToggleForceDoh(!cfg.proxyDnsViaDoh) },
                                leadingIcon = Icons.Rounded.Shield,
                                modifier = Modifier.testTag("doh_hero_force_toggle")
                            )
                            CompactChoiceChip(
                                label = if (cfg.adTrackerShieldEnabled) "Ad Shield: ON" else "Ad Shield: OFF",
                                selected = cfg.adTrackerShieldEnabled,
                                onClick = { onToggleAdShield(!cfg.adTrackerShieldEnabled) },
                                modifier = Modifier.testTag("doh_hero_ad_shield_toggle")
                            )
                        }
                    }
                }
            }

            // Primary Action Row (Add Custom / Benchmark All / Flush Cache)
            item(key = "doh_actions_row", contentType = "actions") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onClearEndpointTest()
                            showAddDialog = true
                        },
                        modifier = Modifier
                            .weight(1.1f)
                            .heightIn(min = 48.dp)
                            .testTag("doh_add_custom_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.cd_add_custom_doh),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.action_add_doh_provider),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = onBenchmarkAll,
                        enabled = !diagnostics.benchmarkLoading,
                        modifier = Modifier
                            .weight(1.1f)
                            .heightIn(min = 48.dp)
                            .testTag("doh_benchmark_all_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                    ) {
                        if (diagnostics.benchmarkLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Testing…", maxLines = 1)
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = stringResource(R.string.action_benchmark_doh),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onFlushDnsCache,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("doh_flush_cache_button"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = "Flush DNS cache",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Live Endpoint Test Feedback Banner (when probing from cards)
            item(key = "doh_probe_banner", contentType = "banner") {
                AnimatedVisibility(visible = !showAddDialog && (diagnostics.endpointTesting || diagnostics.endpointTestResult != null)) {
                    val res = diagnostics.endpointTestResult
                    RelayCardSurface(
                        modifier = Modifier.testTag("doh_live_probe_banner"),
                        containerColor = when {
                            diagnostics.endpointTesting -> MaterialTheme.colorScheme.surfaceContainerHigh
                            res?.success == true -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.58f)
                        },
                        accentBorderColor = when {
                            diagnostics.endpointTesting -> null
                            res?.success == true -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            else -> MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (diagnostics.endpointTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Probing RFC 8484 DoH endpoint…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            } else if (res != null) {
                                Icon(
                                    imageVector = if (res.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (res.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (res.success) {
                                            "${res.providerName} verified in ${res.latencyMs}ms"
                                        } else {
                                            "${res.providerName} probe failed"
                                        },
                                        style = MaterialTheme.typography.labelLarge.tabularNumbers(),
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (res.success) {
                                            "${res.domain} -> ${res.answers.joinToString(", ")}"
                                        } else {
                                            res.errorMessage ?: "Unable to reach HTTPS endpoint"
                                        },
                                        style = MaterialTheme.typography.bodySmall.tabularMono(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = onClearEndpointTest,
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Dismiss probe result",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Filter Chips Row
            item(key = "doh_filters_row", contentType = "filter_row") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(DohProviderFilter.entries, key = { it.id }, contentType = { "filter_chip" }) { filter ->
                        val label = if (filter == DohProviderFilter.CUSTOM) {
                            "${filter.label} (${cfg.customDohProviders.size})"
                        } else {
                            filter.label
                        }
                        CompactChoiceChip(
                            label = label,
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            modifier = Modifier.testTag("doh_filter_${filter.id}")
                        )
                    }
                }
            }

            // Built-In Common Providers Section
            if (filteredBuiltIn.isNotEmpty()) {
                item(key = "doh_builtin_header", contentType = "section_header") {
                    SectionHeader(
                        title = "Trusted Public Providers (${filteredBuiltIn.size})",
                        accentColor = MaterialTheme.colorScheme.primary,
                        trailing = {
                            Text(
                                text = "Tap or switch to activate",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    )
                }

                if (adaptiveSpec.cardColumns >= 2) {
                    items(
                        items = builtInPairs,
                        key = { pair -> pair.joinToString("|") { it.id } },
                        contentType = { "builtin_provider_pair" }
                    ) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { provider ->
                                val isSelected = cfg.dohProvider == provider
                                val benchmark = diagnostics.benchmarkResults[provider]
                                val isFastest = diagnostics.fastestProvider == provider && benchmark?.success == true
                                Box(modifier = Modifier.weight(1f)) {
                                    BuiltInDohProviderCard(
                                        provider = provider,
                                        isSelected = isSelected,
                                        benchmark = benchmark,
                                        isFastest = isFastest,
                                        onSelect = { onSelectBuiltInProvider(provider) },
                                        onTest = { onTestEndpoint(provider.url, provider.displayName, "") }
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    items(filteredBuiltIn, key = { it.id }, contentType = { "builtin_provider" }) { provider ->
                        val isSelected = cfg.dohProvider == provider
                        val benchmark = diagnostics.benchmarkResults[provider]
                        val isFastest = diagnostics.fastestProvider == provider && benchmark?.success == true
                        BuiltInDohProviderCard(
                            provider = provider,
                            isSelected = isSelected,
                            benchmark = benchmark,
                            isFastest = isFastest,
                            onSelect = { onSelectBuiltInProvider(provider) },
                            onTest = { onTestEndpoint(provider.url, provider.displayName, "") }
                        )
                    }
                }
            }

            // Custom Providers Section
            if (showCustomSection) {
                item(key = "doh_custom_header", contentType = "section_header") {
                    SectionHeader(
                        title = "Custom DoH Endpoints (${cfg.customDohProviders.size})",
                        accentColor = MaterialTheme.colorScheme.secondary,
                        trailing = {
                            Text(
                                text = "RFC 8484 HTTPS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    )
                }

                if (cfg.customDohProviders.isEmpty()) {
                    item(key = "doh_custom_empty", contentType = "empty_state") {
                        EmptyStatePanel(
                            icon = Icons.Rounded.Public,
                            title = "No Custom DoH Providers Added Yet",
                            subtitle = "Add your personal NextDNS, Control D, Cisco OpenDNS, or self-hosted HTTPS DNS endpoint with optional bootstrap IP pinning.",
                            iconTint = MaterialTheme.colorScheme.secondary,
                            iconContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                            actionLabel = "Add Custom Provider",
                            actionTestTag = "doh_empty_add_button",
                            onAction = {
                                onClearEndpointTest()
                                showAddDialog = true
                            },
                            modifier = Modifier.testTag("doh_custom_empty_card")
                        )
                    }
                } else if (adaptiveSpec.cardColumns >= 2) {
                    items(
                        items = customPairs,
                        key = { pair -> pair.joinToString("|") { it.id } },
                        contentType = { "custom_provider_pair" }
                    ) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            pair.forEach { entry ->
                                val isSelected = cfg.dohProvider == DohProvider.CUSTOM &&
                                    (activeCustomId == entry.id || cfg.customDohUrl.equals(entry.url, ignoreCase = true))
                                Box(modifier = Modifier.weight(1f)) {
                                    CustomDohProviderCard(
                                        entry = entry,
                                        isSelected = isSelected,
                                        benchmark = diagnostics.customBenchmarkResults[entry.id],
                                        onSelect = { onSelectCustomProvider(entry.id) },
                                        onTest = {
                                            onTestEndpoint(entry.url, entry.name, entry.bootstrapIps.joinToString(", "))
                                        },
                                        onDelete = { onRemoveCustomProvider(entry.id) }
                                    )
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    items(cfg.customDohProviders, key = { it.id }, contentType = { "custom_provider" }) { entry ->
                        val isSelected = cfg.dohProvider == DohProvider.CUSTOM &&
                            (activeCustomId == entry.id || cfg.customDohUrl.equals(entry.url, ignoreCase = true))
                        CustomDohProviderCard(
                            entry = entry,
                            isSelected = isSelected,
                            benchmark = diagnostics.customBenchmarkResults[entry.id],
                            onSelect = { onSelectCustomProvider(entry.id) },
                            onTest = {
                                onTestEndpoint(entry.url, entry.name, entry.bootstrapIps.joinToString(", "))
                            },
                            onDelete = { onRemoveCustomProvider(entry.id) }
                        )
                    }
                }
            }

            item(key = "doh_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showAddDialog) {
        AddCustomDohProviderDialog(
            isTesting = diagnostics.endpointTesting,
            testResult = diagnostics.endpointTestResult,
            onTestEndpoint = onTestEndpoint,
            onSave = onAddCustomProvider,
            onDismiss = {
                showAddDialog = false
                onClearEndpointTest()
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuiltInDohProviderCard(
    provider: DohProvider,
    isSelected: Boolean,
    benchmark: DohBenchmarkItem?,
    isFastest: Boolean,
    onSelect: () -> Unit,
    onTest: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onSelect)
            .testTag("doh_card_${provider.id}"),
        containerColor = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        accentBorderColor = if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TonalIconBadge(
                    icon = Icons.Rounded.Dns,
                    contentDescription = null,
                    containerColor = if (isSelected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    iconTint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = provider.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isFastest) {
                            ProtocolPill(
                                label = "FASTEST",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                    Text(
                        text = "${provider.subtitle} • ${provider.jurisdiction}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Switch(
                    checked = isSelected,
                    onCheckedChange = { checked -> if (checked) onSelect() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("doh_switch_${provider.id}")
                )
            }

            Text(
                text = provider.privacySummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = provider.url,
                style = MaterialTheme.typography.labelSmall.tabularMono(),
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (provider.noLogging) {
                        ProtocolPill(
                            label = "NO-LOG",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (provider.blocksMalware) {
                        ProtocolPill(
                            label = "MALWARE",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                    if (provider.blocksAds) {
                        ProtocolPill(
                            label = "AD BLOCK",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                    if (provider.supportsDnssec) {
                        ProtocolPill(
                            label = "DNSSEC",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (benchmark != null) {
                        ProtocolPill(
                            label = if (benchmark.success && benchmark.latencyMs != null) {
                                "${benchmark.latencyMs}ms"
                            } else {
                                "UNREACHABLE"
                            },
                            containerColor = if (benchmark.success) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            contentColor = if (benchmark.success) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }

                IconButton(
                    onClick = onTest,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("doh_test_${provider.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = stringResource(R.string.cd_test_doh_provider),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomDohProviderCard(
    entry: CustomDohProviderEntry,
    isSelected: Boolean,
    benchmark: CustomDohBenchmarkItem?,
    onSelect: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onSelect)
            .testTag("doh_custom_card_${entry.id}"),
        containerColor = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        accentBorderColor = if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = entry.url,
                        style = MaterialTheme.typography.labelSmall.tabularMono(),
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = isSelected,
                    onCheckedChange = { checked -> if (checked) onSelect() },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("doh_custom_switch_${entry.id}")
                )
            }

            if (entry.note.isNotBlank()) {
                Text(
                    text = entry.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProtocolPill(
                        label = "CUSTOM HTTPS",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    if (entry.bootstrapIps.isNotEmpty()) {
                        ProtocolPill(
                            label = "PIN ${entry.bootstrapIps.first()}",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (benchmark != null) {
                        ProtocolPill(
                            label = if (benchmark.success && benchmark.latencyMs != null) {
                                "${benchmark.latencyMs}ms"
                            } else {
                                "FAILED"
                            },
                            containerColor = if (benchmark.success) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            contentColor = if (benchmark.success) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            }
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onTest,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("doh_custom_test_${entry.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = stringResource(R.string.cd_test_doh_provider),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("doh_custom_delete_${entry.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete_custom_doh),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}
