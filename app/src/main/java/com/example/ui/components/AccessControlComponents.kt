package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AccessAddressType
import com.example.model.AccessControlMode
import com.example.model.AccessControlRule
import com.example.model.AccessListType
import com.example.network.AccessControlEngine
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun AccessControlManagerCard(
    mode: AccessControlMode,
    rules: List<AccessControlRule>,
    onSelectMode: (AccessControlMode) -> Unit,
    onAddRule: (rawAddress: String, listType: AccessListType, label: String) -> String?,
    onRemoveRule: (AccessControlRule) -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by rememberSaveable {
        mutableStateOf(
            if (mode == AccessControlMode.WHITELIST) AccessListType.WHITELIST
            else AccessListType.BLACKLIST
        )
    }
    var addressInput by rememberSaveable { mutableStateOf("") }
    var labelInput by rememberSaveable { mutableStateOf("") }
    var validationError by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(mode) {
        when (mode) {
            AccessControlMode.BLACKLIST -> activeTab = AccessListType.BLACKLIST
            AccessControlMode.WHITELIST -> activeTab = AccessListType.WHITELIST
            AccessControlMode.DISABLED -> Unit
        }
    }

    val blacklistRules = remember(rules) {
        rules.filter { it.listType == AccessListType.BLACKLIST }
    }
    val whitelistRules = remember(rules) {
        rules.filter { it.listType == AccessListType.WHITELIST }
    }
    val displayedRules = if (activeTab == AccessListType.BLACKLIST) blacklistRules else whitelistRules
    val detectedPreview = remember(addressInput) {
        AccessControlEngine.parseAndValidateAddress(addressInput)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("access_control_manager_card"),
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
            // Header + Policy Mode Selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = when (mode) {
                        AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.primaryContainer
                        AccessControlMode.BLACKLIST -> MaterialTheme.colorScheme.errorContainer
                        AccessControlMode.DISABLED -> MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (mode) {
                                AccessControlMode.WHITELIST -> Icons.Rounded.VerifiedUser
                                AccessControlMode.BLACKLIST -> Icons.Rounded.Block
                                AccessControlMode.DISABLED -> Icons.Rounded.AdminPanelSettings
                            },
                            contentDescription = "Hotspot Access Control Policy",
                            tint = when (mode) {
                                AccessControlMode.WHITELIST -> MaterialTheme.colorScheme.onPrimaryContainer
                                AccessControlMode.BLACKLIST -> MaterialTheme.colorScheme.onErrorContainer
                                AccessControlMode.DISABLED -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Hotspot Access Policy",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = mode.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AccessControlMode.entries.forEach { option ->
                    CompactChoiceChip(
                        label = option.label,
                        selected = mode == option,
                        onClick = {
                            onSelectMode(option)
                            onShowMessage("Access policy: ${option.label} mode")
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("access_mode_${option.id}")
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // List Switcher (Blacklist vs Whitelist)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactChoiceChip(
                    label = "Blacklist (${blacklistRules.size})",
                    selected = activeTab == AccessListType.BLACKLIST,
                    onClick = {
                        activeTab = AccessListType.BLACKLIST
                        validationError = null
                    },
                    leadingIcon = Icons.Rounded.Block,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("access_list_tab_blacklist")
                )
                CompactChoiceChip(
                    label = "Whitelist (${whitelistRules.size})",
                    selected = activeTab == AccessListType.WHITELIST,
                    onClick = {
                        activeTab = AccessListType.WHITELIST
                        validationError = null
                    },
                    leadingIcon = Icons.Rounded.VerifiedUser,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("access_list_tab_whitelist")
                )
            }

            // Add Rule Form (IPv4, CIDR, IPv6, or MAC)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = addressInput,
                    onValueChange = {
                        addressInput = it
                        validationError = null
                    },
                    label = {
                        Text(
                            if (activeTab == AccessListType.BLACKLIST) "IP, CIDR, or MAC to Blacklist"
                            else "IP, CIDR, or MAC to Whitelist"
                        )
                    },
                    placeholder = { Text("192.168.43.25 or AA:BB:CC:DD:EE:FF") },
                    singleLine = true,
                    isError = validationError != null,
                    trailingIcon = {
                        if (detectedPreview != null) {
                            ProtocolPill(
                                label = detectedPreview.type.badge,
                                containerColor = if (detectedPreview.type == AccessAddressType.MAC) {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.secondaryContainer
                                },
                                contentColor = if (detectedPreview.type == AccessAddressType.MAC) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                },
                                modifier = Modifier.padding(end = 8.dp)
                            )
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("access_rule_address_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it.take(32) },
                        label = { Text("Device label (optional)") },
                        placeholder = { Text("e.g. Work Laptop") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("access_rule_label_input")
                    )
                    Button(
                        onClick = {
                            val err = onAddRule(addressInput, activeTab, labelInput)
                            if (err != null) {
                                validationError = err
                            } else {
                                val target = if (activeTab == AccessListType.BLACKLIST) "Blacklist" else "Whitelist"
                                onShowMessage("Added ${addressInput.trim()} to $target")
                                addressInput = ""
                                labelInput = ""
                                validationError = null
                            }
                        },
                        modifier = Modifier
                            .heightIn(min = 54.dp)
                            .testTag("access_rule_add_button"),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add access rule",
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

            // Active Rules List
            if (displayedRules.isEmpty()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Text(
                        text = if (activeTab == AccessListType.BLACKLIST) {
                            "No blacklisted IP or MAC addresses yet. Add a device IP, subnet CIDR (e.g. 192.168.43.0/24), or hardware MAC above."
                        } else {
                            "No whitelisted IP or MAC addresses yet. When Whitelist mode is active, only listed devices can route traffic through RelayGate."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    displayedRules.forEach { rule ->
                        AccessRuleRow(
                            rule = rule,
                            onRemove = {
                                onRemoveRule(rule)
                                onShowMessage("Removed ${rule.address} from ${rule.listType.label}")
                            }
                        )
                    }
                }
            }

            // Helpful Android 10+ MAC resolution note
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(15.dp)
                )
                Text(
                    text = "Enforced live across HTTPS, SOCKS5 & Private DNS (DoH). Hardware MACs auto-resolve via the local neighbor table where permitted, or can be bound per device on the Dashboard.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AccessRuleRow(
    rule: AccessControlRule,
    onRemove: () -> Unit
) {
    val isBlacklist = rule.listType == AccessListType.BLACKLIST
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("access_rule_item_${rule.address}"),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (isBlacklist) MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
            else MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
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
                label = rule.addressType.badge,
                containerColor = if (rule.addressType == AccessAddressType.MAC) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (rule.addressType == AccessAddressType.MAC) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                }
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rule.address,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (rule.label.isNotBlank()) {
                    Text(
                        text = rule.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("remove_access_rule_${rule.address}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Remove rule ${rule.address}",
                    tint = if (isBlacklist) AmberWarning else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun AccessControlDialog(
    mode: AccessControlMode,
    rules: List<AccessControlRule>,
    onSelectMode: (AccessControlMode) -> Unit,
    onAddRule: (rawAddress: String, listType: AccessListType, label: String) -> String?,
    onRemoveRule: (AccessControlRule) -> Unit,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "IP & MAC Access Control",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                AccessControlManagerCard(
                    mode = mode,
                    rules = rules,
                    onSelectMode = onSelectMode,
                    onAddRule = onAddRule,
                    onRemoveRule = onRemoveRule,
                    onShowMessage = onShowMessage
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("access_control_dialog_done")
            ) {
                Text("Done")
            }
        }
    )
}

@Composable
fun BindMacDialog(
    clientIp: String,
    initialMac: String?,
    onConfirmBind: (String) -> String?,
    onDismiss: () -> Unit
) {
    var macInput by rememberSaveable(clientIp) { mutableStateOf(initialMac.orEmpty()) }
    var errorText by rememberSaveable(clientIp) { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Memory,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Bind Hardware MAC",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Associate the hardware MAC address for $clientIp so MAC Blacklist & Whitelist rules match even when Android restricts ARP table access.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = macInput,
                    onValueChange = {
                        macInput = it
                        errorText = null
                    },
                    label = { Text("MAC Address") },
                    placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                    singleLine = true,
                    isError = errorText != null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bind_mac_input")
                )
                if (errorText != null) {
                    Text(
                        text = errorText.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val err = onConfirmBind(macInput)
                    if (err != null) {
                        errorText = err
                    } else {
                        onDismiss()
                    }
                },
                modifier = Modifier.testTag("bind_mac_confirm_button")
            ) {
                Text("Save MAC")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("bind_mac_cancel_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
