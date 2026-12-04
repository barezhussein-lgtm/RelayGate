package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SettingsSuggest
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AppRole
import com.example.model.GatewayConfig
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge
import com.example.ui.theme.tabularNumbers

@Composable
internal fun SettingsHubPane(
    config: GatewayConfig,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedCategory: SettingsCategory?,
    inactiveExpanded: Boolean,
    onToggleInactiveExpanded: () -> Unit,
    isIgnoringBatteryOptimizations: Boolean,
    isTwoPane: Boolean,
    onSelectCategory: (SettingsCategory) -> Unit,
    onQuickToggle: (toggleId: String, enabled: Boolean) -> Unit,
    onSearchToggle: (entryId: String, enabled: Boolean) -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier
) {
    val sections = remember(config.appRole) { SettingsCatalog.sectionsForRole(config.appRole) }
    val quickToggles = remember(config.appRole, config) {
        SettingsCatalog.quickToggles(config.appRole, config)
    }
    val allSearchEntries = remember(config, config.appRole, isIgnoringBatteryOptimizations) {
        SettingsCatalog.buildSearchEntries(
            config = config,
            role = config.appRole,
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations
        )
    }
    val filteredEntries = remember(allSearchEntries, searchQuery) {
        SettingsCatalog.filterSearchEntries(allSearchEntries, searchQuery)
    }
    val roleAccent = if (config.appRole == AppRole.CLIENT) {
        MaterialTheme.colorScheme.secondary
    } else {
        MaterialTheme.colorScheme.primary
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Live Settings Search Bar
        item(key = "hub_search", contentType = "search") {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_search_input"),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(stringResource(R.string.settings_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("settings_search_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_settings_clear_search),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            )
        }

        // 2. Role-Aware Quick-Toggle Strip
        item(key = "hub_quick_toggles", contentType = "quick_toggles") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeader(
                    title = stringResource(R.string.settings_quick_toggles_label),
                    accentColor = roleAccent,
                    trailing = {
                        ProtocolPill(
                            label = if (config.appRole == AppRole.CLIENT) "CLIENT" else "HOST",
                            containerColor = if (config.appRole == AppRole.CLIENT) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            contentColor = if (config.appRole == AppRole.CLIENT) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        )
                    }
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(quickToggles, key = { it.id }, contentType = { "quick_toggle_chip" }) { spec ->
                        FilterChip(
                            selected = spec.checked,
                            onClick = { onQuickToggle(spec.id, !spec.checked) },
                            label = {
                                Text(
                                    text = spec.label,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            leadingIcon = if (spec.checked) {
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
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = if (config.appRole == AppRole.CLIENT) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                },
                                selectedLabelColor = if (config.appRole == AppRole.CLIENT) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                selectedLeadingIconColor = if (config.appRole == AppRole.CLIENT) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                }
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag(spec.testTag)
                        )
                    }
                }
            }
        }

        // 3. Search Results OR Categorized Hub
        if (searchQuery.isNotBlank()) {
            item(key = "hub_search_header", contentType = "section_header") {
                SectionHeader(
                    title = "Matches (${filteredEntries.size})",
                    accentColor = roleAccent
                )
            }
            if (filteredEntries.isEmpty()) {
                item(key = "hub_search_empty", contentType = "empty_state") {
                    EmptyStatePanel(
                        icon = Icons.Rounded.SearchOff,
                        title = "No Matching Settings",
                        subtitle = "Nothing matched \"$searchQuery\". Try terms like MTU, DoH, QoS, AMOLED, or Ports.",
                        iconTint = roleAccent,
                        iconContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        actionLabel = "Clear Search",
                        onAction = { onSearchQueryChange("") }
                    )
                }
            } else {
                item(key = "hub_search_results", contentType = "search_results_card") {
                    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    RelayCardSurface(modifier = Modifier.testTag("settings_search_results_card")) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            filteredEntries.forEachIndexed { index, entry ->
                                SettingsSearchResultRow(
                                    entry = entry,
                                    onOpenCategory = { onSelectCategory(entry.category) },
                                    onToggle = { enabled -> onSearchToggle(entry.id, enabled) }
                                )
                                if (index < filteredEntries.lastIndex) {
                                    HorizontalDivider(color = dividerColor)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Primary Active-Role Categories
            item(key = "hub_primary_header", contentType = "section_header") {
                SectionHeader(
                    title = sections.primaryTitle,
                    accentColor = roleAccent
                )
            }
            item(key = "hub_primary_card", contentType = "category_group") {
                CategoryGroupCard(
                    categories = sections.primaryCategories,
                    config = config,
                    selectedCategory = selectedCategory,
                    highlightSelection = isTwoPane,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    onSelectCategory = onSelectCategory
                )
            }

            // Shared App & Display Categories
            item(key = "hub_shared_header", contentType = "section_header") {
                SectionHeader(
                    title = stringResource(R.string.settings_section_shared),
                    accentColor = MaterialTheme.colorScheme.tertiary
                )
            }
            item(key = "hub_shared_card", contentType = "category_group") {
                CategoryGroupCard(
                    categories = sections.sharedCategories,
                    config = config,
                    selectedCategory = selectedCategory,
                    highlightSelection = isTwoPane,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    onSelectCategory = onSelectCategory
                )
            }

            // Tucked Inactive-Role Categories
            item(key = "hub_inactive_tucked", contentType = "inactive_role_card") {
                RelayCardSurface(
                    modifier = Modifier.testTag("settings_inactive_role_card"),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .clickable(onClick = onToggleInactiveExpanded)
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("settings_inactive_role_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TonalIconBadge(
                                icon = if (config.appRole == AppRole.HOST) Icons.Rounded.VpnLock else Icons.Rounded.Router,
                                contentDescription = sections.inactiveTitle,
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 38.dp
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sections.inactiveTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.settings_inactive_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = if (inactiveExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = if (inactiveExpanded) "Collapse inactive mode settings" else "Expand inactive mode settings",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        AnimatedVisibility(
                            visible = inactiveExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                                HorizontalDivider(color = dividerColor)
                                sections.inactiveCategories.forEachIndexed { idx, cat ->
                                    SettingsHubCategoryRow(
                                        category = cat,
                                        summary = SettingsCatalog.categorySummary(cat, config, isIgnoringBatteryOptimizations),
                                        badge = SettingsCatalog.categoryBadge(cat, config),
                                        selected = isTwoPane && selectedCategory == cat,
                                        onClick = { onSelectCategory(cat) }
                                    )
                                    if (idx < sections.inactiveCategories.lastIndex) {
                                        HorizontalDivider(color = dividerColor)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "hub_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun CategoryGroupCard(
    categories: List<SettingsCategory>,
    config: GatewayConfig,
    selectedCategory: SettingsCategory?,
    highlightSelection: Boolean,
    isIgnoringBatteryOptimizations: Boolean,
    onSelectCategory: (SettingsCategory) -> Unit
) {
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    RelayCardSurface {
        Column(modifier = Modifier.fillMaxWidth()) {
            categories.forEachIndexed { idx, category ->
                SettingsHubCategoryRow(
                    category = category,
                    summary = SettingsCatalog.categorySummary(category, config, isIgnoringBatteryOptimizations),
                    badge = SettingsCatalog.categoryBadge(category, config),
                    selected = highlightSelection && selectedCategory == category,
                    onClick = { onSelectCategory(category) }
                )
                if (idx < categories.lastIndex) {
                    HorizontalDivider(color = dividerColor)
                }
            }
        }
    }
}

@Composable
private fun SettingsHubCategoryRow(
    category: SettingsCategory,
    summary: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit
) {
    val (icon, containerColor, tintColor) = categoryVisualSpec(category)
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)
        } else {
            Color.Transparent
        },
        border = if (selected) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("settings_cat_${category.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TonalIconBadge(
                icon = icon,
                contentDescription = category.title,
                containerColor = containerColor,
                iconTint = tintColor,
                size = 40.dp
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
                        text = category.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (badge != null) {
                        ProtocolPill(
                            label = badge,
                            containerColor = containerColor,
                            contentColor = tintColor
                        )
                    }
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsSearchResultRow(
    entry: SettingsSearchEntry,
    onOpenCategory: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val (_, containerColor, tintColor) = categoryVisualSpec(entry.category)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onOpenCategory)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("settings_search_result_${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                ProtocolPill(
                    label = entry.category.title,
                    containerColor = containerColor,
                    contentColor = tintColor
                )
            }
            Text(
                text = entry.subtitle,
                style = MaterialTheme.typography.bodySmall.tabularNumbers(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (entry.isToggle) {
            Switch(
                checked = entry.checked,
                onCheckedChange = onToggle,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("settings_search_toggle_${entry.id}")
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Open ${entry.category.title}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun categoryVisualSpec(category: SettingsCategory): Triple<ImageVector, Color, Color> = when (category) {
    SettingsCategory.HOST_PORTS_BINDING -> Triple(
        Icons.Rounded.Router,
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.onPrimaryContainer
    )
    SettingsCategory.HOST_DNS_PRIVACY -> Triple(
        Icons.Rounded.Dns,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer
    )
    SettingsCategory.HOST_UPSTREAM_ENGINES -> Triple(
        Icons.Rounded.Speed,
        MaterialTheme.colorScheme.primaryContainer,
        MaterialTheme.colorScheme.onPrimaryContainer
    )
    SettingsCategory.HOST_ACCESS_SECURITY -> Triple(
        Icons.Rounded.Security,
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
        MaterialTheme.colorScheme.onErrorContainer
    )
    SettingsCategory.CLIENT_TUNNEL_DATA -> Triple(
        Icons.Rounded.VpnLock,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer
    )
    SettingsCategory.CLIENT_SPLIT_TUNNELING -> Triple(
        Icons.Rounded.Apps,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer
    )
    SettingsCategory.CLIENT_TRUSTED_HOTSPOTS -> Triple(
        Icons.Rounded.WifiFind,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer
    )
    SettingsCategory.CLIENT_TUNING_DNS -> Triple(
        Icons.Rounded.AutoAwesome,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer
    )
    SettingsCategory.SHARED_APPEARANCE -> Triple(
        Icons.Rounded.Palette,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer
    )
    SettingsCategory.SHARED_SYSTEM_RESET -> Triple(
        Icons.Rounded.SettingsSuggest,
        MaterialTheme.colorScheme.surfaceContainerHigh,
        MaterialTheme.colorScheme.primary
    )
}
