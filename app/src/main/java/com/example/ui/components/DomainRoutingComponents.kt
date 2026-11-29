package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.DomainRouteAction
import com.example.model.DomainRoutingRule
import com.example.model.GatewayConfig
import com.example.model.ServiceReachabilityState
import com.example.model.SpeedtestBypassPreset
import com.example.network.DomainRoutingEngine
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.RelayTheme

private enum class DomainRuleFilter(val label: String) {
    ALL("All"),
    BYPASS("Bypass"),
    SOCKS5("SOCKS5")
}

/**
 * Interactive configuration card for defining domain-specific routing rules:
 * - Bypass (DIRECT) for local/banking/streaming traffic
 * - Route via SOCKS5 Proxy for targeted domains (enforced in both /proxy.pac and HTTP->SOCKS5 chaining)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DomainRoutingManagerCard(
    config: GatewayConfig,
    lanIp: String,
    serviceReachabilityState: ServiceReachabilityState = ServiceReachabilityState(),
    onAddRule: (rawPattern: String, action: DomainRouteAction, note: String) -> String?,
    onRemoveRule: (DomainRoutingRule) -> Unit,
    onToggleRuleAction: (DomainRoutingRule) -> Unit,
    onCheckSpeedtestServices: () -> Unit = {},
    onToggleSpeedtestPreset: (SpeedtestBypassPreset) -> Unit = {},
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedAction by rememberSaveable { mutableStateOf(DomainRouteAction.SOCKS5) }
    var domainInput by rememberSaveable { mutableStateOf("") }
    var noteInput by rememberSaveable { mutableStateOf("") }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }
    var ruleFilter by rememberSaveable { mutableStateOf(DomainRuleFilter.ALL) }
    var testDomainInput by rememberSaveable { mutableStateOf("") }
    var showPacPreview by rememberSaveable { mutableStateOf(false) }

    val rules = config.domainRoutingRules
    val bypassCount = config.bypassDomainRules.size
    val socksCount = config.socks5DomainRules.size

    val filteredRules = remember(rules, ruleFilter) {
        when (ruleFilter) {
            DomainRuleFilter.ALL -> rules
            DomainRuleFilter.BYPASS -> rules.filter { it.action == DomainRouteAction.BYPASS }
            DomainRuleFilter.SOCKS5 -> rules.filter { it.action == DomainRouteAction.SOCKS5 }
        }
    }

    val testMatchResult = remember(testDomainInput, rules) {
        val trimmed = testDomainInput.trim()
        if (trimmed.isEmpty()) null else DomainRoutingEngine.matchRule(trimmed, rules)
    }

    val pacScriptPreview = remember(config, lanIp, showPacPreview) {
        if (showPacPreview) DomainRoutingEngine.buildPacScript(lanIp, config) else ""
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("domain_routing_manager_card"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.AltRoute,
                            contentDescription = "Domain-specific routing rules",
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Split-Domain Traffic Routing",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "$bypassCount bypass  •  $socksCount SOCKS5  •  Active in PAC & HTTP bridge",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = { showPacPreview = !showPacPreview },
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .testTag("toggle_pac_preview_button"),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = "Preview PAC script",
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (showPacPreview) "Hide PAC" else "PAC", style = MaterialTheme.typography.labelMedium)
                }
            }

            if (!config.socksEnabled && socksCount > 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = RelayTheme.semanticColors.warningContainer
                ) {
                    Text(
                        text = "SOCKS5 bridge is currently toggled OFF on the Gateway tab. Enable SOCKS5 so SOCKS5 domain rules route through :${config.socksPort}.",
                        style = MaterialTheme.typography.labelSmall,
                        color = RelayTheme.semanticColors.onWarningContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                    )
                }
            }

            // Speedtest & VPN-Blocked Services Presets + Live Reachability Check
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("speedtest_bypass_presets_card"),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Speedtest & VPN-Blocked Services",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "VPN stays strict by default. Tap a preset only if your VPN blocks that service.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onCheckSpeedtestServices,
                            enabled = !serviceReachabilityState.isTesting,
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .testTag("check_speedtest_services_button"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            if (serviceReachabilityState.isTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.NetworkCheck,
                                    contentDescription = "Check speedtest service reachability",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (serviceReachabilityState.isTesting) "Checking…" else "Test",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DomainRoutingEngine.SPEEDTEST_BYPASS_PRESETS.forEach { preset ->
                            val isPresetActive = preset.domains.all { dom ->
                                val normalized = DomainRoutingEngine.normalizeAndValidatePattern(dom) ?: dom
                                rules.any {
                                    it.pattern.equals(normalized, ignoreCase = true) &&
                                        it.action == DomainRouteAction.BYPASS
                                }
                            }
                            FilterChip(
                                selected = isPresetActive,
                                onClick = { onToggleSpeedtestPreset(preset) },
                                leadingIcon = if (isPresetActive) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else {
                                    null
                                },
                                label = { Text("${preset.label} Bypass") },
                                modifier = Modifier.testTag("speedtest_preset_${preset.id}")
                            )
                        }
                    }

                    if (serviceReachabilityState.hasTested || serviceReachabilityState.isTesting) {
                        Text(
                            text = serviceReachabilityState.summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (serviceReachabilityState.items.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                serviceReachabilityState.items.forEach { item ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (item.reachable) {
                                                Icons.Rounded.CheckCircle
                                            } else {
                                                Icons.Rounded.ErrorOutline
                                            },
                                            contentDescription = null,
                                            tint = if (item.reachable) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.error
                                            },
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.serviceName,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = if (item.reachable && item.latencyMs != null) {
                                                    "${item.latencyMs}ms • ${item.detail}"
                                                } else {
                                                    item.detail
                                                },
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily
                                                ),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (!item.reachable && item.suggestedPresetId != null) {
                                            val matchedPreset = DomainRoutingEngine.SPEEDTEST_BYPASS_PRESETS
                                                .firstOrNull { it.id == item.suggestedPresetId }
                                            if (matchedPreset != null) {
                                                OutlinedButton(
                                                    onClick = { onToggleSpeedtestPreset(matchedPreset) },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                    modifier = Modifier.heightIn(min = 34.dp),
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Text("Bypass", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Action Selector for new rule (SOCKS5 Proxy vs Host VPN Bypass)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactChoiceChip(
                    label = "Route via SOCKS5",
                    selected = selectedAction == DomainRouteAction.SOCKS5,
                    onClick = { selectedAction = DomainRouteAction.SOCKS5 },
                    leadingIcon = Icons.Rounded.Hub,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("domain_route_action_socks5")
                )
                CompactChoiceChip(
                    label = "VPN Bypass (Uplink)",
                    selected = selectedAction == DomainRouteAction.BYPASS,
                    onClick = { selectedAction = DomainRouteAction.BYPASS },
                    leadingIcon = Icons.Rounded.Public,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("domain_route_action_bypass")
                )
            }

            // Add Domain Rule Form
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = domainInput,
                    onValueChange = {
                        domainInput = it
                        validationError = null
                    },
                    label = {
                        Text(
                            if (selectedAction == DomainRouteAction.SOCKS5) "Domain to route via SOCKS5"
                            else "Domain to bypass VPN (Host Direct Uplink)"
                        )
                    },
                    placeholder = { Text("netflix.com or *.bank.example.com") },
                    singleLine = true,
                    isError = validationError != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("domain_route_pattern_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it.take(32) },
                        label = { Text("Label (optional)") },
                        placeholder = { Text("e.g. Local Banking / Media") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("domain_route_note_input")
                    )
                    Button(
                        onClick = {
                            val err = onAddRule(domainInput, selectedAction, noteInput)
                            if (err != null) {
                                validationError = err
                            } else {
                                onShowMessage("Added ${selectedAction.badge} rule for ${domainInput.trim()}")
                                domainInput = ""
                                noteInput = ""
                                validationError = null
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 54.dp)
                            .testTag("domain_route_add_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add domain routing rule",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Add")
                    }
                }

                if (validationError != null) {
                    Text(
                        text = validationError.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            // Live PAC Preview (collapsible)
            AnimatedVisibility(visible = showPacPreview) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "LIVE /proxy.pac OUTPUT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = pacScriptPreview,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Filter Pills
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DomainRuleFilter.entries.forEach { filter ->
                    val count = when (filter) {
                        DomainRuleFilter.ALL -> rules.size
                        DomainRuleFilter.BYPASS -> bypassCount
                        DomainRuleFilter.SOCKS5 -> socksCount
                    }
                    FilterChip(
                        selected = ruleFilter == filter,
                        onClick = { ruleFilter = filter },
                        label = { Text("${filter.label} ($count)") },
                        modifier = Modifier.testTag("domain_rule_filter_${filter.name.lowercase()}")
                    )
                }
            }

            // Rules List
            if (filteredRules.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = "No domain routing rules defined yet. Add domains to bypass the proxy directly or force routing through RelayGate's SOCKS5 proxy (:${config.socksPort}).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    filteredRules.forEach { rule ->
                        DomainRoutingRuleRow(
                            rule = rule,
                            onToggleAction = {
                                onToggleRuleAction(rule)
                                val next = if (rule.action == DomainRouteAction.BYPASS) "SOCKS5" else "BYPASS"
                                onShowMessage("${rule.pattern} -> $next")
                            },
                            onRemove = {
                                onRemoveRule(rule)
                                onShowMessage("Removed routing rule ${rule.pattern}")
                            }
                        )
                    }
                }
            }

            // Live Domain Route Tester
            if (rules.isNotEmpty()) {
                OutlinedTextField(
                    value = testDomainInput,
                    onValueChange = { testDomainInput = it },
                    label = { Text("Test how a domain routes") },
                    placeholder = { Text("e.g. api.netflix.com") },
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
                        .testTag("domain_route_tester_input")
                )

                if (testDomainInput.isNotBlank()) {
                    val outcomeText = when (testMatchResult?.action) {
                        DomainRouteAction.BYPASS ->
                            "Matches ${testMatchResult.pattern} -> HOST VPN BYPASS (Direct Uplink)"
                        DomainRouteAction.SOCKS5 ->
                            "Matches ${testMatchResult.pattern} -> SOCKS5 ($lanIp:${config.socksPort})"
                        null ->
                            "No custom rule matched -> Default Gateway Proxy ($lanIp:${config.httpPort})"
                    }
                    val outcomeColor = when (testMatchResult?.action) {
                        DomainRouteAction.BYPASS -> RelayTheme.semanticColors.warning
                        DomainRouteAction.SOCKS5 -> MaterialTheme.colorScheme.secondary
                        null -> MaterialTheme.colorScheme.primary
                    }
                    Text(
                        text = outcomeText,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = outcomeColor
                    )
                }
            }
        }
    }
}

@Composable
private fun DomainRoutingRuleRow(
    rule: DomainRoutingRule,
    onToggleAction: () -> Unit,
    onRemove: () -> Unit
) {
    val isSocks = rule.action == DomainRouteAction.SOCKS5
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("domain_rule_row_${rule.pattern}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isSocks) MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
            else RelayTheme.semanticColors.warning.copy(alpha = 0.35f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ProtocolPill(
                label = rule.action.badge,
                containerColor = if (isSocks) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    RelayTheme.semanticColors.warningContainer
                },
                contentColor = if (isSocks) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    RelayTheme.semanticColors.onWarningContainer
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rule.pattern,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (rule.note.isNotBlank()) {
                    Text(
                        text = rule.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onToggleAction,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("swap_domain_rule_${rule.pattern}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = "Switch ${rule.pattern} between Bypass and SOCKS5",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("delete_domain_rule_${rule.pattern}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove domain rule ${rule.pattern}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
