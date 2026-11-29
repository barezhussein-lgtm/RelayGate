package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.DohLookupResult
import com.example.network.ProxySecurityGuard
import com.example.ui.theme.JetBrainsMonoFontFamily

data class DohQuickTemplate(
    val label: String,
    val name: String,
    val url: String,
    val bootstrapIps: String,
    val note: String
)

private val customDohTemplates = listOf(
    DohQuickTemplate(
        label = "NextDNS",
        name = "NextDNS",
        url = "https://dns.nextdns.io/",
        bootstrapIps = "45.90.28.0, 45.90.30.0",
        note = "Append your NextDNS profile ID to the URL"
    ),
    DohQuickTemplate(
        label = "Control D",
        name = "Control D Free",
        url = "https://freedns.controld.com/p2",
        bootstrapIps = "76.76.2.2",
        note = "Ads & malware filtering over HTTPS"
    ),
    DohQuickTemplate(
        label = "OpenDNS",
        name = "Cisco OpenDNS",
        url = "https://doh.opendns.com/dns-query",
        bootstrapIps = "208.67.222.222, 208.67.220.220",
        note = "Phishing protection & global anycast"
    ),
    DohQuickTemplate(
        label = "LibreDNS",
        name = "LibreDNS",
        url = "https://doh.libredns.gr/dns-query",
        bootstrapIps = "116.202.176.26",
        note = "No-log community resolver (Europe)"
    )
)

@Composable
fun AddCustomDohProviderDialog(
    isTesting: Boolean,
    testResult: DohLookupResult?,
    onTestEndpoint: (url: String, name: String, bootstrapIps: String) -> Unit,
    onSave: (
        name: String,
        url: String,
        bootstrapIps: String,
        note: String,
        activateImmediately: Boolean
    ) -> String?,
    onDismiss: () -> Unit
) {
    var nameInput by rememberSaveable { mutableStateOf("") }
    var urlInput by rememberSaveable { mutableStateOf("https://") }
    var bootstrapInput by rememberSaveable { mutableStateOf("") }
    var noteInput by rememberSaveable { mutableStateOf("") }
    var activateNow by rememberSaveable { mutableStateOf(true) }
    var submitError by rememberSaveable { mutableStateOf<String?>(null) }

    val sanitizedName = remember(nameInput) { ProxySecurityGuard.sanitizeDohProviderName(nameInput) }
    val urlValidationError = remember(urlInput) {
        if (urlInput.trim() == "https://" || urlInput.isBlank()) {
            "Enter a full RFC 8484 HTTPS endpoint URL"
        } else {
            ProxySecurityGuard.validateDohEndpointUrl(urlInput)
        }
    }
    val bootstrapValidationError = remember(bootstrapInput) {
        ProxySecurityGuard.parseAndValidateDohBootstrapIps(bootstrapInput).second
    }
    val canSave = sanitizedName.length >= 2 && urlValidationError == null && bootstrapValidationError == null

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Add Custom DoH Provider",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Quick Starter Templates",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(
                        items = customDohTemplates,
                        key = { it.url },
                        contentType = { "doh_template" }
                    ) { tpl ->
                        CompactChoiceChip(
                            label = tpl.label,
                            selected = urlInput.trim().equals(tpl.url, ignoreCase = true),
                            onClick = {
                                nameInput = tpl.name
                                urlInput = tpl.url
                                bootstrapInput = tpl.bootstrapIps
                                noteInput = tpl.note
                                submitError = null
                            },
                            modifier = Modifier.testTag("doh_template_${tpl.label.lowercase().replace(" ", "_")}")
                        )
                    }
                }

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it.take(40)
                        submitError = null
                    },
                    label = { Text("Provider Name") },
                    placeholder = { Text("e.g. My NextDNS") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("doh_dialog_name_input")
                )

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        submitError = null
                    },
                    label = { Text("HTTPS DoH Endpoint URL") },
                    placeholder = { Text("https://dns.example.com/dns-query") },
                    singleLine = true,
                    isError = urlInput.trim() != "https://" && urlValidationError != null,
                    supportingText = {
                        if (urlValidationError == null) {
                            Text(
                                text = "Verified HTTPS endpoint (loopback & private LAN targets blocked)",
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (urlInput.trim() != "https://") {
                            Text(
                                text = urlValidationError,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("doh_dialog_url_input")
                )

                OutlinedTextField(
                    value = bootstrapInput,
                    onValueChange = {
                        bootstrapInput = it
                        submitError = null
                    },
                    label = { Text("Bootstrap IPv4 (Optional)") },
                    placeholder = { Text("45.90.28.0, 45.90.30.0") },
                    singleLine = true,
                    isError = bootstrapValidationError != null,
                    supportingText = {
                        if (bootstrapValidationError != null) {
                            Text(bootstrapValidationError, color = MaterialTheme.colorScheme.error)
                        } else {
                            Text("Public IPv4 addresses prevent circular DNS lookups")
                        }
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("doh_dialog_bootstrap_input")
                )

                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it.take(80) },
                    label = { Text("Privacy Note (Optional)") },
                    placeholder = { Text("e.g. No-log family filter") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("doh_dialog_note_input")
                )

                // Live Test Button + Result
                FilledTonalButton(
                    onClick = {
                        onTestEndpoint(
                            urlInput.trim(),
                            sanitizedName.ifBlank { "Custom DoH" },
                            bootstrapInput.trim()
                        )
                    },
                    enabled = !isTesting && urlValidationError == null && bootstrapValidationError == null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("doh_dialog_test_button"),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (isTesting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Testing RFC 8484 Endpoint…")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.NetworkCheck,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_test_doh_endpoint))
                    }
                }

                if (testResult != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = if (testResult.success) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (testResult.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (testResult.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = if (testResult.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = if (testResult.success) {
                                    "Verified (${testResult.latencyMs}ms) -> ${testResult.answers.firstOrNull() ?: "OK"}"
                                } else {
                                    testResult.errorMessage ?: "Endpoint probe failed"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Activate immediately",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Switch(
                        checked = activateNow,
                        onCheckedChange = { activateNow = it },
                        modifier = Modifier.testTag("doh_dialog_activate_switch")
                    )
                }

                if (submitError != null) {
                    Text(
                        text = submitError.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val err = onSave(
                        sanitizedName,
                        urlInput.trim(),
                        bootstrapInput.trim(),
                        noteInput.trim(),
                        activateNow
                    )
                    if (err != null) {
                        submitError = err
                    } else {
                        onDismiss()
                    }
                },
                enabled = canSave,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("doh_dialog_save_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text("Save Provider")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("doh_dialog_cancel_button")
            ) {
                Text("Cancel")
            }
        }
    )
}
