package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VpnLock
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.AdaptiveLayoutSpec
import com.example.ui.components.CompactChoiceChip
import com.example.ui.components.EmptyStatePanel
import com.example.ui.components.ProtocolPill
import com.example.ui.components.RelayCardSurface
import com.example.ui.components.SectionHeader
import com.example.ui.components.TonalIconBadge

enum class GuideCategory(val id: String, val label: String) {
    ALL("all", "All Topics"),
    QUICK_START("quick_start", "Quick Start"),
    MONITOR("monitor", "Monitor & QoS"),
    CLIENT_VPN("client_vpn", "Client VPN"),
    PRIVACY("privacy", "Privacy & DNS"),
    TIPS("tips", "Tips & Fixes")
}

@Immutable
data class FeatureGuideTopic(
    val id: String,
    val category: GuideCategory,
    val title: String,
    val badge: String,
    val summary: String,
    val bullets: List<String>,
    val icon: ImageVector
)

object RelayGateGuideCatalog {

    val topics: List<FeatureGuideTopic> = listOf(
        FeatureGuideTopic(
            id = "host_gateway",
            category = GuideCategory.QUICK_START,
            title = "Host Gateway & Lean Proxy Workflow",
            badge = "HOST MODE",
            summary = "Runs lean by default (HTTP/HTTPS, SOCKS5 & VPN socket pinning only) while keeping Private DNS, QoS, Zero-Config, LAN Scan, and Audit Logging OFF until manually enabled.",
            bullets = listOf(
                "Step 1 (VPN + Hotspot): Connect your VPN app and start Built-In Wi-Fi Direct (192.168.49.1) or System Hotspot.",
                "Step 2 (Core Proxy): Tap Start Gateway — only HTTP/HTTPS & SOCKS5 endpoints with VPN pinning start for minimal battery and CPU.",
                "Step 3 (Share & Monitor): Share credentials on the Gateway tab and watch per-device traffic in Monitor.",
                "Step 4 (Optional Add-Ons): Expand Optional Engines or open Config -> Optional Add-Ons to turn on Private DoH, Fair QoS, Zero-Config PAC/Beacon, LAN Auto-Scan, or Audit Vault only when needed."
            ),
            icon = Icons.Rounded.Router
        ),
        FeatureGuideTopic(
            id = "client_mode",
            category = GuideCategory.QUICK_START,
            title = "1-Tap Client Mode & 1 / 2 / All 3 Ports",
            badge = "CLIENT MODE",
            summary = "Install RelayGate on a second Android phone or tablet and switch to Client Mode for zero-typing VPN routing.",
            bullets = listOf(
                "Auto-Discovery finds your Host phone over Wi-Fi Direct or Hotspot and checks which ports are live.",
                "All 3 Ports (HTTP + SOCKS5 + DoH): Best all-around coverage — system web proxy, raw TCP apps (games/speedtests), and encrypted DNS.",
                "2 Ports (HTTP + DoH): Ultra-lightweight browsing with encrypted DNS and zero raw-TCP TUN overhead.",
                "1 Port: Pick HTTP-only, SOCKS5-only, or DoH-only whenever you only want one specific channel routed through the Host."
            ),
            icon = Icons.Rounded.VpnLock
        ),
        FeatureGuideTopic(
            id = "throughput_monitor",
            category = GuideCategory.MONITOR,
            title = "Real-Time Throughput Monitor Dashboard",
            badge = "MONITOR TAB",
            summary = "Track live per-device download/upload speeds and proportional data consumption across all connected clients.",
            bullets = listOf(
                "Live Area Chart: Displays real-time throughput curves per device. Switch between Total, RX Down, or TX Up, and drag across the chart to inspect exact timestamps.",
                "Usage Bars: Compares cumulative Download (RX) vs Upload (TX) per device with percentage share.",
                "Share Donut: Visualizes which device is using the largest slice of your hotspot data. Tap any device chip or slice to isolate it."
            ),
            icon = Icons.Rounded.ShowChart
        ),
        FeatureGuideTopic(
            id = "fair_qos",
            category = GuideCategory.MONITOR,
            title = "Fair QoS Engine & Throughput Profiles",
            badge = "OPTIONAL",
            summary = "OFF by default so core proxying runs lock-free at full speed. Enable manually when sharing across many busy devices.",
            bullets = listOf(
                "Fair QoS gives interactive traffic a Fast Lane while reserving a minimum bandwidth floor for every active device.",
                "Toggle Fair QoS ON from Monitor, Optional Engines, or Config -> Optional Add-Ons, then tap High / Normal / Low on any device card.",
                "Max Throughput profile uses 256 KB TCP windows and 64 KB pooled slabs for top speed; Balanced RAM trims buffers for older phones."
            ),
            icon = Icons.Rounded.Speed
        ),
        FeatureGuideTopic(
            id = "client_data_handling",
            category = GuideCategory.CLIENT_VPN,
            title = "Client VPN Data Handling & Leak Protection",
            badge = "DATA GUARD",
            summary = "Full VPN-grade controls built into Client Mode for stability, privacy, and Host data protection.",
            bullets = listOf(
                "Tunnel MTU (1280–1500 B): Automatically aligns TCP MSS (MTU - 40) to prevent packet fragmentation stalls on WireGuard or cellular uplinks. 1420 B is ideal for most VPNs.",
                "Strict IPv6 Leak Protection: Captures IPv6 (::/0) inside the local TUN and drops it cleanly so dual-stack Wi-Fi networks cannot bypass your IPv4 tunnel.",
                "Bypass Local LAN: Keeps printers, routers, and Chromecast reachable directly. Even when disabled, your Host Gateway IP is always excluded to prevent loops.",
                "Session Data Cap & Metered Saver: Set an automatic disconnect limit (250 MB – 5 GB) and mark the VPN metered so Android pauses Play Store & cloud backups.",
                "Auto-Reconnect Watchdog & Always-On: Monitors Host RTT every 6s and automatically rebuilds the tunnel after Wi-Fi drops, plus offers a 1-tap shortcut to Android's system Kill-Switch."
            ),
            icon = Icons.Rounded.Tune
        ),
        FeatureGuideTopic(
            id = "split_tunneling",
            category = GuideCategory.CLIENT_VPN,
            title = "Per-App Split Tunneling",
            badge = "CLIENT MODE",
            summary = "Control exactly which apps use the RelayGate tunnel and which stay direct on local Wi-Fi.",
            bullets = listOf(
                "Exclude Apps: Route everything through the Host except chosen apps (great for banking apps, local smart-home remotes, or LAN casting).",
                "Only Selected: Route only chosen apps through the Host VPN while leaving all other device apps direct.",
                "RelayGate always excludes itself automatically so discovery probes and protected sockets never loop."
            ),
            icon = Icons.Rounded.Apps
        ),
        FeatureGuideTopic(
            id = "auto_tuning",
            category = GuideCategory.MONITOR,
            title = "Auto Tuning Engine & Snapshot Rollback",
            badge = "MANUAL OPT-IN",
            summary = "Runs OFF by default. When manually turned ON, Auto Tuning uses in-app permissions to dynamically tune buffers, QoS, DoH resolver speed, and Client VPN MTU for best-effort speed and stability.",
            bullets = listOf(
                "No Extra Android System Prompts: All 4 permissions (Proxy QoS & Buffers, Client VPN MTU & Failover, DoH Benchmark & Switch, Safety & Health Monitor) operate cleanly inside RelayGate.",
                "Max Speed & Latency Default: Expands TCP relay windows (256 KB) and pool headroom (8–10 MB), keeps Fair QoS off for single-device speed, switches DoH when another resolver leads by ≥15ms, and sets MTU 1420.",
                "Stability & Memory Safeguards: Automatically steps buffers down under JVM memory pressure and clamps Client VPN MTU (1380/1280 B) if jitter or reconnects spike.",
                "Automatic Snapshot Rollback: Turning Auto Tuning ON saves your manual configuration; turning it OFF restores every setting back to your original manual snapshot."
            ),
            icon = Icons.Rounded.Tune
        ),
        FeatureGuideTopic(
            id = "doh_ad_shield",
            category = GuideCategory.PRIVACY,
            title = "Private DoH DNS, Ad Shield & Domain Rules",
            badge = "OPTIONAL",
            summary = "Optional encrypted DNS server, tracker blocking, and custom per-domain routing — all off by default until enabled.",
            bullets = listOf(
                "Toggle Private DNS (DoH) Relay or Force DoH ON from DNS & Audit or Config to encrypt lookups via Cloudflare, Quad9, Google, AdGuard, or custom DoH.",
                "Enable Ad & Tracker Privacy Shield manually to block common ad and telemetry domains right at the DNS layer.",
                "Domain Routing Rules let you bypass specific domains (including 1-tap presets for Ookla Speedtest & Fast.com) or force domains over SOCKS5."
            ),
            icon = Icons.Rounded.Dns
        ),
        FeatureGuideTopic(
            id = "access_audit",
            category = GuideCategory.PRIVACY,
            title = "IP/MAC Access Control & Encrypted Audit Vault",
            badge = "OPTIONAL",
            summary = "Control who can use your hotspot gateway and optionally record tamper-evident local connection logs.",
            bullets = listOf(
                "Blacklist Mode blocks unwanted guests by IP or hardware MAC; Whitelist Mode locks the gateway strictly to approved devices.",
                "Encrypted Audit Vault Logging defaults to OFF for zero background disk writes. Turn it ON in DNS & Audit or Config to store AES-256-GCM logs with SHA-256 chain verification and CSV export."
            ),
            icon = Icons.Rounded.Security
        ),
        FeatureGuideTopic(
            id = "smartphone_tips",
            category = GuideCategory.TIPS,
            title = "Smartphone Reliability & Troubleshooting",
            badge = "BEST PRACTICES",
            summary = "Keep your Host and Client phones fast and uninterrupted even with the screen turned off.",
            bullets = listOf(
                "Set Battery to Unrestricted for RelayGate so Android Doze never throttles background proxy sockets.",
                "Keep Warn-Only Fail-Open active if you want hotspot access to stay online with an alert when your phone VPN drops; enable strict Kill-Switch in Config if you prefer blocking all hotspot traffic until the VPN returns.",
                "If your VPN app exposes a local SOCKS5/HTTP port (such as Clash, V2Ray, or Orbot), enable Upstream VPN Proxy Chaining in Config -> Upstream VPN Proxy Ports.",
                "If a speed test or banking app fails over Client Mode, try lowering Tunnel MTU to 1380/1280 B or adding that app to Exclude Apps in Split Tunneling."
            ),
            icon = Icons.Rounded.Build
        )
    )

    fun filterTopics(query: String, category: GuideCategory): List<FeatureGuideTopic> {
        val clean = query.trim().lowercase()
        return topics.filter { topic ->
            val categoryMatches = category == GuideCategory.ALL || topic.category == category
            if (!categoryMatches) return@filter false
            if (clean.isEmpty()) return@filter true
            topic.title.lowercase().contains(clean) ||
                topic.summary.lowercase().contains(clean) ||
                topic.badge.lowercase().contains(clean) ||
                topic.bullets.any { it.lowercase().contains(clean) }
        }
    }
}

@Composable
fun GuideScreen(
    isClientMode: Boolean = false,
    onJumpToGateway: () -> Unit = {},
    onJumpToMonitor: () -> Unit = {},
    onJumpToConfig: () -> Unit = {},
    adaptiveSpec: AdaptiveLayoutSpec = AdaptiveLayoutSpec(),
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(GuideCategory.ALL) }
    var expandedTopicIds by rememberSaveable { mutableStateOf(setOf("host_gateway", "client_mode")) }

    val visibleTopics = remember(searchQuery, selectedCategory) {
        RelayGateGuideCatalog.filterTopics(searchQuery, selectedCategory)
    }
    val topicPairs = remember(visibleTopics, adaptiveSpec.cardColumns) {
        if (adaptiveSpec.cardColumns >= 2) visibleTopics.chunked(2) else emptyList()
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = adaptiveSpec.maxContentWidth)
                .testTag("guide_screen_list"),
            contentPadding = PaddingValues(horizontal = adaptiveSpec.horizontalPadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Guide Header & Quick Jump Card
            item(key = "guide_header", contentType = "header") {
                RelayCardSurface(
                    shape = MaterialTheme.shapes.large,
                    accentBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            TonalIconBadge(
                                icon = Icons.Rounded.MenuBook,
                                contentDescription = null,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                iconTint = MaterialTheme.colorScheme.primary
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.guide_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.guide_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (isClientMode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onJumpToGateway,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("guide_jump_tunnel"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(stringResource(R.string.nav_tunnel), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onJumpToConfig,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("guide_jump_config"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(stringResource(R.string.nav_settings), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onJumpToGateway,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("guide_jump_gateway"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(stringResource(R.string.nav_gateway), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                FilledTonalButton(
                                    onClick = onJumpToMonitor,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("guide_jump_monitor"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(stringResource(R.string.nav_clients), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = onJumpToConfig,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("guide_jump_config"),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                                ) {
                                    Text(stringResource(R.string.nav_settings), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            // Search Input
            item(key = "guide_search", contentType = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("guide_search_input"),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    placeholder = { Text(stringResource(R.string.guide_search_placeholder)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear guide search",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                )
            }

            // Category Filter Chips
            item(key = "guide_categories", contentType = "filter_row") {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    items(GuideCategory.entries, key = { it.id }, contentType = { "category_chip" }) { cat ->
                        CompactChoiceChip(
                            label = cat.label,
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            modifier = Modifier.testTag("guide_category_${cat.id}")
                        )
                    }
                }
            }

            item(key = "guide_section_header", contentType = "section_header") {
                SectionHeader(
                    title = "Feature Reference (${visibleTopics.size})",
                    accentColor = MaterialTheme.colorScheme.primary,
                    trailing = {
                        Text(
                            text = "Tap any card to expand",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                )
            }

            if (visibleTopics.isEmpty()) {
                item(key = "guide_empty", contentType = "empty_state") {
                    EmptyStatePanel(
                        icon = Icons.Rounded.SearchOff,
                        title = "No Matching Topics",
                        subtitle = "No guide topics match \"$searchQuery\" in ${selectedCategory.label}.",
                        iconTint = MaterialTheme.colorScheme.secondary,
                        iconContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        actionLabel = "Reset Filters",
                        onAction = {
                            searchQuery = ""
                            selectedCategory = GuideCategory.ALL
                        }
                    )
                }
            } else if (adaptiveSpec.cardColumns >= 2) {
                items(
                    items = topicPairs,
                    key = { pair -> pair.joinToString("|") { it.id } },
                    contentType = { "topic_card_pair" }
                ) { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        pair.forEach { topic ->
                            val expanded = searchQuery.isNotBlank() || topic.id in expandedTopicIds
                            Box(modifier = Modifier.weight(1f)) {
                                FeatureGuideTopicCard(
                                    topic = topic,
                                    expanded = expanded,
                                    onToggleExpand = {
                                        expandedTopicIds = if (topic.id in expandedTopicIds) {
                                            expandedTopicIds - topic.id
                                        } else {
                                            expandedTopicIds + topic.id
                                        }
                                    }
                                )
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                items(visibleTopics, key = { it.id }, contentType = { "topic_card" }) { topic ->
                    val expanded = searchQuery.isNotBlank() || topic.id in expandedTopicIds
                    FeatureGuideTopicCard(
                        topic = topic,
                        expanded = expanded,
                        onToggleExpand = {
                            expandedTopicIds = if (topic.id in expandedTopicIds) {
                                expandedTopicIds - topic.id
                            } else {
                                expandedTopicIds + topic.id
                            }
                        }
                    )
                }
            }

            item(key = "guide_bottom_spacer", contentType = "spacer") { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun FeatureGuideTopicCard(
    topic: FeatureGuideTopic,
    expanded: Boolean,
    onToggleExpand: () -> Unit
) {
    RelayCardSurface(
        modifier = Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggleExpand)
            .testTag("guide_topic_${topic.id}"),
        accentBorderColor = if (expanded) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        } else {
            null
        }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                TonalIconBadge(
                    icon = topic.icon,
                    contentDescription = null,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    iconTint = MaterialTheme.colorScheme.secondary
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProtocolPill(
                            label = topic.badge,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = topic.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = topic.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) 4 else 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse ${topic.title}" else "Expand ${topic.title}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                    topic.bullets.forEach { bullet ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = bullet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}
