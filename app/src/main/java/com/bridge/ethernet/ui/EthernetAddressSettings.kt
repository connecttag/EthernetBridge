package com.bridge.ethernet.ui

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bridge.ethernet.EthernetBridgeApp
import com.bridge.ethernet.R
import com.bridge.ethernet.model.*

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun EthernetAddressSettings(app: EthernetBridgeApp, settings: EthernetBridgeSettings) {
    val context = LocalContext.current
    var showEditSheet by remember { mutableStateOf(false) }

    val modeLabelRes = when (settings.ethernetAddressMode) {
        EthernetAddressMode.SYSTEM -> R.string.address_mode_system
        EthernetAddressMode.AUTOMATIC_LOCAL -> R.string.address_mode_automatic
        EthernetAddressMode.MANUAL_LOCAL -> R.string.address_mode_manual
    }
    val modeHintRes = when (settings.ethernetAddressMode) {
        EthernetAddressMode.SYSTEM -> R.string.address_system_hint
        EthernetAddressMode.AUTOMATIC_LOCAL -> R.string.address_automatic_hint
        EthernetAddressMode.MANUAL_LOCAL -> R.string.address_manual_hint
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.48f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Lan,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.section_ethernet_address),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedButton(onClick = { showEditSheet = true }) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_edit_rule))
                }
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(modeLabelRes),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(modeHintRes),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (settings.ethernetPeerAddress.isNotBlank()) {
                        Text(
                            text = "${stringResource(R.string.field_ethernet_peer)}: ${settings.ethernetPeerAddress}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (settings.ethernetAddressMode == EthernetAddressMode.MANUAL_LOCAL && settings.ethernetLocalAddress.isNotBlank()) {
                        Text(
                            text = "${stringResource(R.string.field_ethernet_local)}: ${settings.ethernetLocalAddress}/${settings.ethernetPrefixLength}",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_system_network_settings))
            }
        }
    }

    if (showEditSheet) {
        var mode by remember(settings.ethernetAddressMode) { mutableStateOf(settings.ethernetAddressMode) }
        var local by remember(settings.ethernetLocalAddress) { mutableStateOf(settings.ethernetLocalAddress) }
        var peer by remember(settings.ethernetPeerAddress) { mutableStateOf(settings.ethernetPeerAddress) }
        var prefix by remember(settings.ethernetPrefixLength) { mutableStateOf(settings.ethernetPrefixLength.toString()) }

        ModalBottomSheet(
            onDismissRequest = { showEditSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp)
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.section_ethernet_address),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        EthernetAddressMode.SYSTEM to R.string.address_mode_system,
                        EthernetAddressMode.AUTOMATIC_LOCAL to R.string.address_mode_automatic,
                        EthernetAddressMode.MANUAL_LOCAL to R.string.address_mode_manual
                    ).forEach { (value, label) ->
                        FilterChip(
                            selected = mode == value,
                            onClick = { mode = value },
                            label = { Text(stringResource(label)) }
                        )
                    }
                }
                Text(
                    text = stringResource(
                        when (mode) {
                            EthernetAddressMode.SYSTEM -> R.string.address_system_hint
                            EthernetAddressMode.AUTOMATIC_LOCAL -> R.string.address_automatic_hint
                            EthernetAddressMode.MANUAL_LOCAL -> R.string.address_manual_hint
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (mode != EthernetAddressMode.SYSTEM) {
                    OutlinedTextField(
                        value = peer,
                        onValueChange = { peer = it },
                        label = { Text(stringResource(R.string.field_ethernet_peer)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (mode == EthernetAddressMode.MANUAL_LOCAL) {
                    OutlinedTextField(
                        value = local,
                        onValueChange = { local = it },
                        label = { Text(stringResource(R.string.field_ethernet_local)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = prefix,
                        onValueChange = { prefix = it },
                        label = { Text(stringResource(R.string.field_ethernet_prefix)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val valid = mode != EthernetAddressMode.MANUAL_LOCAL ||
                    EthernetNetworkPolicy.staticPairValid(local, peer, prefix.toIntOrNull() ?: 0)
                if (!valid) {
                    Text(
                        text = stringResource(R.string.msg_static_profile_invalid),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showEditSheet = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = {
                            app.updateSettings(
                                settings.copy(
                                    ethernetAddressMode = mode,
                                    autoConfigureStaticIp = mode != EthernetAddressMode.SYSTEM,
                                    ethernetLocalAddress = local.trim(),
                                    ethernetPeerAddress = peer.trim(),
                                    ethernetPrefixLength = prefix.toIntOrNull() ?: 24
                                )
                            )
                            Toast.makeText(context, R.string.msg_settings_saved, Toast.LENGTH_SHORT).show()
                            if (app.ethernetMonitor.interfaceInfo.value.connected) {
                                app.ensureStaticEthernetIpNow()
                            }
                            showEditSheet = false
                        },
                        enabled = valid,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_save_network_profile))
                    }
                }
            }
        }
    }
}
