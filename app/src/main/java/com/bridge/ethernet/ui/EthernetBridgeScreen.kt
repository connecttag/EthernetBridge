package com.bridge.ethernet.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bridge.ethernet.EthernetBridgeApp
import com.bridge.ethernet.R
import com.bridge.ethernet.model.BridgeThemeMode
import com.bridge.ethernet.model.DiscoveredEthernetDevice
import com.bridge.ethernet.model.EthernetBridgeSettings
import com.bridge.ethernet.model.EthernetInterfaceInfo
import com.bridge.ethernet.model.PortForwardRule
import com.bridge.ethernet.model.RelayProtocol
import com.bridge.ethernet.model.RelayTrafficStats
import com.bridge.ethernet.model.WireGuardMode
import com.bridge.ethernet.model.EthernetNetworkPolicy
import com.bridge.ethernet.network.ManagedEthernetLink
import com.bridge.ethernet.vpn.VpnTunnelSnapshot
import com.bridge.ethernet.vpn.VpnTunnelStatus
import kotlinx.coroutines.launch

private val CONNECT_TIMEOUTS = listOf(3, 5, 10, 15)
private val BUFFER_SIZES = listOf(1024, 4096, 8192, 16384)
private val LOG_LIMITS = listOf(50, 100, 250)
private val GATEWAY_PROXY_PORTS = listOf(1080, 8888, 3128)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EthernetBridgeScreen(
    app: EthernetBridgeApp,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onRequestVpnConnect: () -> Unit,
    onImportConfFile: () -> Unit
) {
    val settings by app.settings.collectAsState()
    val ethInfo by app.ethernetMonitor.interfaceInfo.collectAsState()
    val relayStats by app.relayEngine.stats.collectAsState()
    val logs by app.relayEngine.logs.collectAsState()
    val wgState by app.vpnController.state.collectAsState()
    val savedWgText by app.vpnController.configText.collectAsState()

    val isWgFlavor = app.vpnController.isWireGuardFlavor
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val enabledRulesCount = settings.rules.count { it.enabled }

    LaunchedEffect(Unit) {
        app.ethernetMonitor.refresh()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 8.dp
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_dashboard)) }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.Route, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_rules, enabledRulesCount)) }
                )
                if (isWgFlavor) {
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Default.Shield, contentDescription = null) },
                        label = { Text(stringResource(R.string.tab_wireguard)) }
                    )
                }
                val settingsTabIndex = if (isWgFlavor) 3 else 2
                NavigationBarItem(
                    selected = selectedTab == settingsTabIndex,
                    onClick = { selectedTab = settingsTabIndex },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.tab_settings)) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            EthernetHeroBanner(
                isRunning = relayStats.isRunning,
                isWgFlavor = isWgFlavor,
                ethInfo = ethInfo,
                enabledRulesCount = enabledRulesCount,
                totalRulesCount = settings.rules.size,
                onStartService = onStartService,
                onStopService = onStopService,
                onRestartService = {
                    app.startBridgeRuntime()
                    onStartService()
                }
            )

            val settingsTabIndex = if (isWgFlavor) 3 else 2
            when (selectedTab) {
                0 -> EthernetDashboardTab(
                    app = app,
                    settings = settings,
                    ethInfo = ethInfo,
                    wgState = wgState,
                    relayStats = relayStats,
                    logs = logs
                )
                1 -> EthernetRulesTab(
                    app = app,
                    settings = settings,
                    ethInfo = ethInfo,
                    wgState = wgState
                )
                2 -> {
                    if (isWgFlavor) {
                        EthernetWireGuardTab(
                            app = app,
                            settings = settings,
                            wgStatus = wgState.status,
                            wgTunnelIp = wgState.tunnelIp,
                            wgError = wgState.errorCode,
                            rxKb = wgState.rxKilobytes,
                            txKb = wgState.txKilobytes,
                            savedWgText = savedWgText,
                            onRequestVpnConnect = onRequestVpnConnect,
                            onImportConfFile = onImportConfFile
                        )
                    } else {
                        EthernetSettingsAutomationTab(
                            app = app,
                            settings = settings,
                            relayStats = relayStats,
                            isWgFlavor = false
                        )
                    }
                }
                settingsTabIndex -> EthernetSettingsAutomationTab(
                    app = app,
                    settings = settings,
                    relayStats = relayStats,
                    isWgFlavor = isWgFlavor
                )
            }
        }
    }
}

@Composable
private fun EthernetHeroBanner(
    isRunning: Boolean,
    isWgFlavor: Boolean,
    ethInfo: EthernetInterfaceInfo,
    enabledRulesCount: Int,
    totalRulesCount: Int,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onRestartService: () -> Unit
) {
    val gradientColors = if (isRunning) {
        listOf(Color(0xFF0A322F), Color(0xFF0A242E), MaterialTheme.colorScheme.surface)
    } else {
        listOf(Color(0xFF102430), MaterialTheme.colorScheme.surface)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (isRunning) EthernetBrandColors.EmeraldActive.copy(alpha = 0.55f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
        ),
        colors = CardDefaults.cardColors(containerColor = Color.Transparent)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(gradientColors))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Lan,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlavorBadgePill(isWgFlavor = isWgFlavor)
                        }
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusIndicatorPill(
                    active = isRunning,
                    text = if (isRunning) stringResource(R.string.bridge_state_active)
                    else stringResource(R.string.bridge_state_stopped)
                )
                Text(
                    text = stringResource(R.string.kpi_rules_value, enabledRulesCount, totalRulesCount),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = if (isRunning) onStopService else onStartService,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRunning) EthernetBrandColors.CrimsonError else MaterialTheme.colorScheme.primary
                    )
                ) {
                    Icon(
                        imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (isRunning) R.string.action_stop_bridge else R.string.action_start_bridge),
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (isRunning) {
                    OutlinedButton(onClick = onRestartService) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_restart_bridge), modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun FlavorBadgePill(isWgFlavor: Boolean) {
    val bgColor = if (isWgFlavor) EthernetBrandColors.EmeraldActive.copy(alpha = 0.16f)
    else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val textColor = if (isWgFlavor) EthernetBrandColors.EmeraldActive else MaterialTheme.colorScheme.primary

    Surface(
        shape = RoundedCornerShape(50),
        color = bgColor,
        border = BorderStroke(1.dp, textColor.copy(alpha = 0.4f))
    ) {
        Text(
            text = stringResource(if (isWgFlavor) R.string.flavor_badge_wireguard else R.string.flavor_badge_direct),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = textColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun StatusIndicatorPill(active: Boolean, text: String) {
    val dotColor = if (active) EthernetBrandColors.EmeraldActive else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(50),
        color = dotColor.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.38f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = dotColor
            )
        }
    }
}

@Composable
private fun EthernetDashboardTab(
    app: EthernetBridgeApp,
    settings: EthernetBridgeSettings,
    ethInfo: EthernetInterfaceInfo,
    wgState: VpnTunnelSnapshot,
    relayStats: RelayTrafficStats,
    logs: List<String>
) {
    val context = LocalContext.current
    val enabledRules = settings.rules.count { it.enabled }
    var showScannerSheet by remember { mutableStateOf(false) }

    // 2x2 KPI Grid
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        KpiMetricCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.SwapHoriz,
            title = stringResource(R.string.kpi_relay_rx),
            value = stringResource(R.string.kpi_bytes_value, relayStats.rxBytes),
            accent = MaterialTheme.colorScheme.primary
        )
        KpiMetricCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Bolt,
            title = stringResource(R.string.kpi_relay_tx),
            value = stringResource(R.string.kpi_bytes_value, relayStats.txBytes),
            accent = EthernetBrandColors.CyanAccent
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        KpiMetricCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Hub,
            title = stringResource(R.string.kpi_active_sessions),
            value = stringResource(R.string.kpi_sessions_value, relayStats.activeSessions),
            accent = EthernetBrandColors.EmeraldActive
        )
        KpiMetricCard(
            modifier = Modifier.weight(1f),
            icon = Icons.Default.Route,
            title = stringResource(R.string.kpi_active_rules),
            value = stringResource(R.string.kpi_rules_value, relayStats.listeningRules, enabledRules),
            accent = EthernetBrandColors.AmberWarning
        )
    }

    // Ethernet Hardware Interface Card
    SectionCard(
        icon = Icons.Default.Router,
        title = stringResource(R.string.section_eth_interface),
        trailing = {
            OutlinedButton(onClick = { app.ethernetMonitor.refresh() }) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.eth_refresh))
            }
        }
    ) {
        val nonePlaceholder = stringResource(R.string.eth_none_placeholder)
        val statusText = if (ethInfo.connected) {
            stringResource(R.string.eth_status_connected, ethInfo.interfaceName)
        } else {
            stringResource(R.string.eth_status_disconnected)
        }
        StatusIndicatorPill(active = ethInfo.connected, text = statusText)
        Text(stringResource(R.string.generic_bridge_description), style = MaterialTheme.typography.bodySmall)
        if (relayStats.isRunning && !ethInfo.connected) {
            Text(stringResource(R.string.bridge_waiting_ethernet), color = EthernetBrandColors.AmberWarning)
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val ipv4Joined = ethInfo.ipv4Addresses.joinToString(", ").ifBlank { nonePlaceholder }
                Text(
                    text = stringResource(R.string.eth_ip_addresses, ipv4Joined),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = stringResource(R.string.eth_gateway, ethInfo.gateway.ifBlank { nonePlaceholder }),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = stringResource(R.string.eth_mac, ethInfo.macAddress.ifBlank { nonePlaceholder }),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                CopyableTextRow(
                    text = stringResource(R.string.eth_wifi_lan_ip, ethInfo.wifiOrLanIp.ifBlank { nonePlaceholder }),
                    copyValue = ethInfo.wifiOrLanIp,
                    color = MaterialTheme.colorScheme.primary
                )
                if (app.vpnController.isWireGuardFlavor && settings.wireGuardMode == WireGuardMode.WITH_WIREGUARD) {
                    CopyableTextRow(
                        text = stringResource(R.string.eth_wg_tunnel_ip, wgState.tunnelIp.ifBlank { nonePlaceholder }),
                        copyValue = wgState.tunnelIp,
                        color = EthernetBrandColors.EmeraldActive
                    )
                }
                if (ethInfo.staticIpStatus.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.eth_static_ip_status, ethInfo.staticIpStatus),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = EthernetBrandColors.CyanAccent
                    )
                }
                if (settings.enableUserspaceProxy) {
                    val hostForGateway = wgState.tunnelIp.takeIf {
                        app.vpnController.isWireGuardFlavor && settings.wireGuardMode == WireGuardMode.WITH_WIREGUARD && it.isNotBlank()
                    } ?: ethInfo.wifiOrLanIp.ifBlank { "127.0.0.1" }
                    val sampleTargetIp = settings.ethernetPeerAddress.takeIf { it.isNotBlank() }
                        ?: settings.rules.firstOrNull { it.enabled }?.targetIp
                        ?: "192.168.1.64"
                    val pacUrl = "http://$hostForGateway:${settings.userspaceProxyPort}/proxy.pac"
                    val socksEndpoint = "$hostForGateway:${settings.userspaceProxyPort}"
                    val directPrefix = "http://$hostForGateway:${settings.userspaceProxyPort}/ip/$sampleTargetIp/"
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                    CopyableTextRow(
                        text = stringResource(
                            R.string.userspace_proxy_pac_hint,
                            hostForGateway,
                            settings.userspaceProxyPort,
                            sampleTargetIp
                        ),
                        copyValue = pacUrl,
                        color = EthernetBrandColors.EmeraldActive
                    )
                    CopyableTextRow(
                        text = stringResource(
                            R.string.userspace_proxy_socks_hint,
                            hostForGateway,
                            settings.userspaceProxyPort
                        ),
                        copyValue = socksEndpoint,
                        color = EthernetBrandColors.CyanAccent
                    )
                    CopyableTextRow(
                        text = stringResource(
                            R.string.userspace_proxy_direct_hint,
                            hostForGateway,
                            settings.userspaceProxyPort,
                            sampleTargetIp
                        ),
                        copyValue = directPrefix,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { showScannerSheet = true },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_scan_ethernet_devices))
            }

            if (!ethInfo.writeSettingsGranted) {
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(ManagedEthernetLink.createWriteSettingsIntent(context))
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_grant_write_settings))
                }
            } else {
                OutlinedButton(
                    onClick = {
                        app.ensureStaticEthernetIpNow()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Lan, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_apply_static_ip))
                }
            }
        }
    }

    if (showScannerSheet) {
        EthernetSubnetScannerSheet(
            app = app,
            settings = settings,
            onDismiss = { showScannerSheet = false }
        )
    }

    // Live Diagnostics Console Card
    SectionCard(
        icon = Icons.Default.Terminal,
        title = stringResource(R.string.section_diagnostics),
        trailing = {
            OutlinedButton(onClick = { app.relayEngine.clearLogs() }) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.clear_logs))
            }
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(EthernetBrandColors.TerminalBg)
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                .padding(12.dp)
        ) {
            if (logs.isEmpty()) {
                Text(
                    text = stringResource(R.string.log_empty),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = Color(0xFF64748B)
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    logs.forEach { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = EthernetBrandColors.TealPrimary
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EthernetRulesTab(
    app: EthernetBridgeApp,
    settings: EthernetBridgeSettings,
    ethInfo: EthernetInterfaceInfo,
    wgState: VpnTunnelSnapshot
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var ruleNameText by remember { mutableStateOf("") }
    var ruleProtocol by remember { mutableStateOf(RelayProtocol.TCP) }
    var listenPortText by remember { mutableStateOf("8080") }
    var targetIpText by remember { mutableStateOf("") }
    var targetPortText by remember { mutableStateOf("80") }
    var bindToEth by remember { mutableStateOf(true) }
    var editingRuleId by remember { mutableStateOf<String?>(null) }
    var showRuleSheet by remember { mutableStateOf(false) }
    var showScannerSheet by remember { mutableStateOf(false) }

    SectionCard(
        icon = Icons.Default.Route,
        title = stringResource(R.string.section_forwarding_rules),
        trailing = {
            Button(
                onClick = {
                    editingRuleId = null
                    ruleNameText = ""
                    ruleProtocol = RelayProtocol.TCP
                    listenPortText = "8080"
                    targetPortText = "80"
                    targetIpText = settings.ethernetPeerAddress.ifBlank {
                        settings.rules.firstOrNull()?.targetIp.orEmpty()
                    }
                    bindToEth = true
                    showRuleSheet = true
                }
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.action_add_rule))
            }
        }
    ) {
        OutlinedButton(
            onClick = { showScannerSheet = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.action_scan_ethernet_devices))
        }

        if (settings.rules.isEmpty()) {
            Text(
                text = stringResource(R.string.rules_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            settings.rules.forEach { rule ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (rule.enabled) 0.7f else 0.35f),
                    border = BorderStroke(
                        1.dp,
                        if (rule.enabled) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = rule.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = rule.protocol.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = EthernetBrandColors.CyanAccent.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (rule.bindOutboundToEthernet) R.string.rule_bound_eth0
                                                else R.string.rule_bound_any
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EthernetBrandColors.CyanAccent,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        R.string.rule_route_detail,
                                        rule.listenPort,
                                        rule.targetIp,
                                        rule.targetPort
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                val endpoints = buildList {
                                    if (ethInfo.wifiOrLanIp.isNotBlank()) {
                                        add("LAN ${ethInfo.wifiOrLanIp}:${rule.listenPort}")
                                    }
                                    if (wgState.tunnelIp.isNotBlank()) {
                                        add("WG ${wgState.tunnelIp}:${rule.listenPort}")
                                    }
                                }
                                if (endpoints.isNotEmpty()) {
                                    val copyEndpoint = if (wgState.tunnelIp.isNotBlank()) {
                                        "${wgState.tunnelIp}:${rule.listenPort}"
                                    } else {
                                        "${ethInfo.wifiOrLanIp}:${rule.listenPort}"
                                    }
                                    CopyableTextRow(
                                        text = stringResource(R.string.rule_endpoint_hint, endpoints.joinToString(" | ")),
                                        copyValue = copyEndpoint,
                                        color = EthernetBrandColors.EmeraldActive
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = {
                                    editingRuleId = rule.id
                                    ruleNameText = rule.name
                                    ruleProtocol = rule.protocol
                                    listenPortText = rule.listenPort.toString()
                                    targetPortText = rule.targetPort.toString()
                                    targetIpText = rule.targetIp
                                    bindToEth = rule.bindOutboundToEthernet
                                    showRuleSheet = true
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.action_edit_rule))
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { app.toggleRuleEnabled(rule.id, it) }
                                )
                                IconButton(onClick = { app.removeRule(rule.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = stringResource(R.string.action_delete_rule),
                                        tint = EthernetBrandColors.CrimsonError
                                    )
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    if (rule.protocol == RelayProtocol.UDP) {
                                        val msg = context.getString(R.string.msg_udp_test_hint)
                                        app.relayEngine.appendExternalLog(msg)
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                        return@launch
                                    }
                                    val ok = app.ethernetMonitor.probeTargetReachable(rule.targetIp, rule.targetPort,
                                        viaEthernet = rule.bindOutboundToEthernet)
                                    val msg = if (ok) {
                                        context.getString(R.string.msg_target_reachable, rule.targetIp, rule.targetPort)
                                    } else {
                                        context.getString(R.string.msg_target_unreachable, rule.targetIp, rule.targetPort)
                                    }
                                    app.relayEngine.appendExternalLog(msg)
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Lan, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.action_test_target))
                        }
                    }
                }
            }
        }
    }

    if (showScannerSheet) {
        EthernetSubnetScannerSheet(
            app = app,
            settings = settings,
            onDismiss = { showScannerSheet = false }
        )
    }

    if (showRuleSheet) {
        ModalBottomSheet(
            onDismissRequest = { showRuleSheet = false },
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
                    text = stringResource(if (editingRuleId == null) R.string.section_add_rule else R.string.action_save_rule),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.preset_section_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "RTSP"
                            ruleProtocol = RelayProtocol.TCP
                            listenPortText = "8554"
                            targetPortText = "554"
                        },
                        label = { Text(stringResource(R.string.preset_rtsp)) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "HTTP"
                            ruleProtocol = RelayProtocol.TCP
                            listenPortText = "8080"
                            targetPortText = "80"
                        },
                        label = { Text(stringResource(R.string.preset_http)) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "HTTPS"
                            ruleProtocol = RelayProtocol.TCP
                            listenPortText = "8443"
                            targetPortText = "443"
                        },
                        label = { Text(stringResource(R.string.preset_https)) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "SSH"
                            ruleProtocol = RelayProtocol.TCP
                            listenPortText = "2222"
                            targetPortText = "22"
                        },
                        label = { Text(stringResource(R.string.preset_ssh)) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "DNS"
                            ruleProtocol = RelayProtocol.UDP
                            listenPortText = "1053"
                            targetPortText = "53"
                        },
                        label = { Text(stringResource(R.string.preset_dns)) }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            ruleNameText = "Modbus"
                            ruleProtocol = RelayProtocol.TCP
                            listenPortText = "1502"
                            targetPortText = "502"
                        },
                        label = { Text(stringResource(R.string.preset_modbus)) }
                    )
                }

                OutlinedTextField(
                    value = ruleNameText,
                    onValueChange = { ruleNameText = it },
                    label = { Text(stringResource(R.string.field_rule_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = ruleProtocol == RelayProtocol.TCP,
                        onClick = { ruleProtocol = RelayProtocol.TCP },
                        label = { Text(stringResource(R.string.field_protocol_tcp)) }
                    )
                    FilterChip(
                        selected = ruleProtocol == RelayProtocol.UDP,
                        onClick = { ruleProtocol = RelayProtocol.UDP },
                        label = { Text(stringResource(R.string.field_protocol_udp)) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = listenPortText,
                        onValueChange = { listenPortText = it },
                        label = { Text(stringResource(R.string.field_listen_port)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = targetPortText,
                        onValueChange = { targetPortText = it },
                        label = { Text(stringResource(R.string.field_target_port)) },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }

                OutlinedTextField(
                    value = targetIpText,
                    onValueChange = { targetIpText = it },
                    label = { Text(stringResource(R.string.field_target_ip)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                SettingSwitchRow(
                    title = stringResource(R.string.field_bind_to_ethernet),
                    checked = bindToEth,
                    onCheckedChange = { bindToEth = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showRuleSheet = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = {
                            val lPort = listenPortText.toInt()
                            val tPort = targetPortText.toInt()
                            val targetIp = targetIpText.trim()
                            val name = ruleNameText.trim().ifBlank {
                                context.getString(R.string.default_rule_name_format, ruleProtocol.name, lPort)
                            }
                            app.addRule(
                                PortForwardRule(
                                    id = editingRuleId ?: java.util.UUID.randomUUID().toString(),
                                    name = name,
                                    protocol = ruleProtocol,
                                    listenPort = lPort,
                                    targetIp = targetIp,
                                    targetPort = tPort,
                                    bindOutboundToEthernet = bindToEth,
                                    enabled = settings.rules.firstOrNull { it.id == editingRuleId }?.enabled ?: true
                                )
                            )
                            ruleNameText = ""
                            editingRuleId = null
                            showRuleSheet = false
                            Toast.makeText(context, context.getString(R.string.msg_settings_saved), Toast.LENGTH_SHORT).show()
                        },
                        enabled = listenPortText.toIntOrNull() in 1..65535 &&
                            targetPortText.toIntOrNull() in 1..65535 &&
                            EthernetNetworkPolicy.hostValid(targetIpText),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = if (editingRuleId == null) Icons.Default.Add else Icons.Default.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(if (editingRuleId == null) R.string.action_add_rule else R.string.action_save_rule),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EthernetWireGuardTab(
    app: EthernetBridgeApp,
    settings: EthernetBridgeSettings,
    wgStatus: VpnTunnelStatus,
    wgTunnelIp: String,
    wgError: String,
    rxKb: Long,
    txKb: Long,
    savedWgText: String,
    onRequestVpnConnect: () -> Unit,
    onImportConfFile: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var wgConfigDraft by remember(savedWgText) { mutableStateOf(savedWgText) }
    var generatedPublicKey by remember { mutableStateOf("") }
    var showWgConfigSheet by remember { mutableStateOf(false) }

    SectionCard(
        icon = Icons.Default.Shield,
        title = stringResource(R.string.section_vpn_mode)
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.wireGuardMode == WireGuardMode.WITHOUT_WIREGUARD,
                onClick = {
                    app.updateSettings(settings.copy(wireGuardMode = WireGuardMode.WITHOUT_WIREGUARD))
                    scope.launch { app.vpnController.stopTunnel(persistStop = false) }
                },
                label = { Text(stringResource(R.string.mode_without_wireguard)) }
            )
            FilterChip(
                selected = settings.wireGuardMode == WireGuardMode.WITH_WIREGUARD,
                onClick = {
                    app.updateSettings(settings.copy(wireGuardMode = WireGuardMode.WITH_WIREGUARD))
                },
                label = { Text(stringResource(R.string.mode_with_wireguard)) }
            )
        }

        val vpnStatusString = if (settings.wireGuardMode == WireGuardMode.WITHOUT_WIREGUARD) {
            stringResource(R.string.vpn_status_disabled)
        } else {
            when (wgStatus) {
                VpnTunnelStatus.UP -> stringResource(R.string.vpn_status_up)
                VpnTunnelStatus.STARTING -> stringResource(R.string.vpn_status_starting)
                VpnTunnelStatus.DOWN, VpnTunnelStatus.DISABLED -> stringResource(R.string.vpn_status_down)
                VpnTunnelStatus.FAILED -> stringResource(R.string.vpn_status_failed, wgError)
            }
        }

        StatusIndicatorPill(
            active = settings.wireGuardMode == WireGuardMode.WITH_WIREGUARD && wgStatus == VpnTunnelStatus.UP,
            text = stringResource(R.string.vpn_status_label, vpnStatusString)
        )

        if (settings.wireGuardMode == WireGuardMode.WITH_WIREGUARD) {
            if (wgTunnelIp.isNotBlank()) {
                CopyableTextRow(
                    text = stringResource(R.string.eth_wg_tunnel_ip, wgTunnelIp),
                    copyValue = wgTunnelIp,
                    color = EthernetBrandColors.EmeraldActive
                )
            }
            Text(
                text = stringResource(R.string.vpn_stats_format, rxKb, txKb),
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary
            )

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (savedWgText.isNotBlank()) {
                        stringResource(R.string.vpn_config_configured, savedWgText.length)
                    } else {
                        stringResource(R.string.vpn_config_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        wgConfigDraft = savedWgText
                        showWgConfigSheet = true
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_edit_wg_config))
                }

                val isTunnelActive = wgStatus == VpnTunnelStatus.UP || wgStatus == VpnTunnelStatus.STARTING
                Button(
                    onClick = {
                        if (isTunnelActive) {
                            scope.launch { app.vpnController.stopTunnel() }
                        } else {
                            onRequestVpnConnect()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isTunnelActive) EthernetBrandColors.CrimsonError else EthernetBrandColors.EmeraldActive
                    )
                ) {
                    Icon(
                        imageVector = if (isTunnelActive) Icons.Default.Stop else Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(if (isTunnelActive) R.string.vpn_disconnect_now else R.string.vpn_connect_now))
                }
            }
        }
    }

    if (showWgConfigSheet) {
        ModalBottomSheet(
            onDismissRequest = { showWgConfigSheet = false },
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
                    text = stringResource(R.string.action_edit_wg_config),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                OutlinedTextField(
                    value = wgConfigDraft,
                    onValueChange = { wgConfigDraft = it },
                    label = { Text(stringResource(R.string.vpn_config_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                    maxLines = 12
                )

                if (generatedPublicKey.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(modifier = Modifier.padding(10.dp)) {
                            CopyableTextRow(
                                text = stringResource(R.string.vpn_generated_pubkey, generatedPublicKey),
                                copyValue = generatedPublicKey,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onImportConfFile) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.vpn_import_conf))
                    }
                    OutlinedButton(onClick = {
                        val (_, pubKey) = app.vpnController.generateKeyPair()
                        generatedPublicKey = pubKey
                    }) {
                        Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.vpn_generate_keys))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { showWgConfigSheet = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                val res = app.vpnController.saveConfigText(wgConfigDraft)
                                val msg = if (res.isSuccess) R.string.msg_wg_saved else R.string.msg_wg_invalid
                                Toast.makeText(context, context.getString(msg), Toast.LENGTH_SHORT).show()
                                if (res.isSuccess) {
                                    showWgConfigSheet = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.vpn_save_config))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EthernetSettingsAutomationTab(
    app: EthernetBridgeApp,
    settings: EthernetBridgeSettings,
    relayStats: RelayTrafficStats,
    isWgFlavor: Boolean
) {
    val context = LocalContext.current
    var showBackupRestoreSheet by remember { mutableStateOf(false) }

    EthernetAddressSettings(app, settings)

    // 1. Auto-Start & Lifecycle Automation Card
    SectionCard(
        icon = Icons.Default.PowerSettingsNew,
        title = stringResource(R.string.section_automation)
    ) {
        Text(
            text = stringResource(R.string.section_automation_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        SettingSwitchRow(
            title = stringResource(R.string.field_auto_start_boot),
            subtitle = stringResource(R.string.setting_auto_start_boot_desc),
            checked = settings.autoStartOnBoot,
            onCheckedChange = { app.updateSettings(settings.copy(autoStartOnBoot = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_auto_start_launch),
            subtitle = stringResource(R.string.setting_auto_start_launch_desc),
            checked = settings.autoStartOnAppLaunch,
            onCheckedChange = { app.updateSettings(settings.copy(autoStartOnAppLaunch = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_auto_start_eth_link),
            subtitle = stringResource(R.string.setting_auto_start_eth_link_desc),
            checked = settings.autoStartOnEthernetLink,
            onCheckedChange = { app.updateSettings(settings.copy(autoStartOnEthernetLink = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_pause_on_eth_drop),
            subtitle = stringResource(R.string.setting_pause_on_eth_drop_desc),
            checked = settings.pauseOnEthernetDisconnect,
            onCheckedChange = { app.updateSettings(settings.copy(pauseOnEthernetDisconnect = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_connection_watchdog),
            subtitle = stringResource(R.string.setting_connection_watchdog_desc),
            checked = settings.enableConnectionWatchdog,
            onCheckedChange = { app.updateSettings(settings.copy(enableConnectionWatchdog = it)) }
        )

        if (isWgFlavor) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            SettingSwitchRow(
                title = stringResource(R.string.setting_auto_connect_wg),
                subtitle = stringResource(R.string.setting_auto_connect_wg_desc),
                checked = settings.autoConnectWireGuard,
                onCheckedChange = { app.updateSettings(settings.copy(autoConnectWireGuard = it)) }
            )
        }
    }

    // 2. Advanced Routing, Network Tuning & Power Card
    SectionCard(
        icon = Icons.Default.Bolt,
        title = stringResource(R.string.section_advanced_routing)
    ) {
        SettingSwitchRow(
            title = stringResource(R.string.field_enable_userspace_proxy),
            subtitle = stringResource(R.string.field_enable_userspace_proxy_desc),
            checked = settings.enableUserspaceProxy,
            onCheckedChange = { app.updateSettings(settings.copy(enableUserspaceProxy = it)) }
        )

        if (settings.enableUserspaceProxy) {
            SettingSwitchRow(
                title = stringResource(R.string.field_userspace_proxy_allow_all),
                subtitle = stringResource(R.string.field_userspace_proxy_allow_all_desc),
                checked = settings.userspaceProxyAllowAllLan,
                onCheckedChange = { app.updateSettings(settings.copy(userspaceProxyAllowAllLan = it)) }
            )

            Text(
                text = stringResource(R.string.field_userspace_proxy_port),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GATEWAY_PROXY_PORTS.forEach { p ->
                    FilterChip(
                        selected = settings.userspaceProxyPort == p,
                        onClick = { app.updateSettings(settings.copy(userspaceProxyPort = p)) },
                        label = { Text(":$p") }
                    )
                }
            }

            val proxyStatusStr = if (relayStats.userspaceProxyActive) {
                stringResource(R.string.userspace_proxy_status_active, relayStats.userspaceProxyPort)
            } else {
                stringResource(R.string.userspace_proxy_status_inactive)
            }
            StatusIndicatorPill(
                active = relayStats.userspaceProxyActive,
                text = proxyStatusStr
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.field_enable_root_nat),
            subtitle = stringResource(R.string.field_enable_root_nat_desc),
            checked = settings.enableRootNat,
            onCheckedChange = { app.updateSettings(settings.copy(enableRootNat = it)) }
        )

        val natStatusStr = if (relayStats.rootNatActive) {
            stringResource(R.string.root_nat_active, relayStats.rootNatSummary)
        } else {
            stringResource(R.string.root_nat_inactive)
        }
        StatusIndicatorPill(
            active = relayStats.rootNatActive,
            text = stringResource(R.string.root_nat_status, natStatusStr)
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        Text(
            text = stringResource(R.string.setting_connect_timeout),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CONNECT_TIMEOUTS.forEach { sec ->
                FilterChip(
                    selected = settings.connectTimeoutSec == sec,
                    onClick = { app.updateSettings(settings.copy(connectTimeoutSec = sec)) },
                    label = { Text(stringResource(R.string.unit_seconds_format, sec)) }
                )
            }
        }

        Text(
            text = stringResource(R.string.setting_buffer_size),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BUFFER_SIZES.forEach { bytes ->
                FilterChip(
                    selected = settings.bufferSizeBytes == bytes,
                    onClick = { app.updateSettings(settings.copy(bufferSizeBytes = bytes)) },
                    label = { Text(stringResource(R.string.unit_bytes_format, bytes)) }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_tcp_nodelay),
            subtitle = stringResource(R.string.setting_tcp_nodelay_desc),
            checked = settings.tcpNoDelay,
            onCheckedChange = { app.updateSettings(settings.copy(tcpNoDelay = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_keep_cpu_awake),
            subtitle = stringResource(R.string.setting_keep_cpu_awake_desc),
            checked = settings.keepCpuAwake,
            onCheckedChange = { app.updateSettings(settings.copy(keepCpuAwake = it)) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        SettingSwitchRow(
            title = stringResource(R.string.setting_keep_screen_on),
            subtitle = stringResource(R.string.setting_keep_screen_on_desc),
            checked = settings.keepScreenOn,
            onCheckedChange = { app.updateSettings(settings.copy(keepScreenOn = it)) }
        )
    }

    // 3. Appearance & System Reset Card
    SectionCard(
        icon = Icons.Default.Settings,
        title = stringResource(R.string.section_appearance_system)
    ) {
        Text(
            text = stringResource(R.string.setting_theme_mode),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.themeMode == BridgeThemeMode.DARK,
                onClick = { app.updateSettings(settings.copy(themeMode = BridgeThemeMode.DARK)) },
                label = { Text(stringResource(R.string.theme_dark)) }
            )
            FilterChip(
                selected = settings.themeMode == BridgeThemeMode.LIGHT,
                onClick = { app.updateSettings(settings.copy(themeMode = BridgeThemeMode.LIGHT)) },
                label = { Text(stringResource(R.string.theme_light)) }
            )
            FilterChip(
                selected = settings.themeMode == BridgeThemeMode.SYSTEM,
                onClick = { app.updateSettings(settings.copy(themeMode = BridgeThemeMode.SYSTEM)) },
                label = { Text(stringResource(R.string.theme_system)) }
            )
        }

        Text(
            text = stringResource(R.string.setting_max_logs),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LOG_LIMITS.forEach { limit ->
                FilterChip(
                    selected = settings.maxLogLines == limit,
                    onClick = { app.updateSettings(settings.copy(maxLogLines = limit)) },
                    label = { Text(stringResource(R.string.unit_lines_format, limit)) }
                )
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

        OutlinedButton(
            onClick = { showBackupRestoreSheet = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                Icons.Default.FileOpen,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_backup_restore_json),
                fontWeight = FontWeight.SemiBold
            )
        }

        OutlinedButton(
            onClick = {
                app.resetSettingsToDefault()
                Toast.makeText(context, context.getString(R.string.msg_settings_reset), Toast.LENGTH_SHORT).show()
            },
            modifier = Modifier.fillMaxWidth(),
            border = BorderStroke(1.dp, EthernetBrandColors.AmberWarning.copy(alpha = 0.7f))
        ) {
            Icon(
                Icons.Default.RestartAlt,
                contentDescription = null,
                tint = EthernetBrandColors.AmberWarning,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.action_reset_defaults),
                color = EthernetBrandColors.AmberWarning,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    if (showBackupRestoreSheet) {
        var jsonDraft by remember { mutableStateOf(app.exportSettingsJson()) }
        ModalBottomSheet(
            onDismissRequest = { showBackupRestoreSheet = false },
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
                    text = stringResource(R.string.backup_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.backup_sheet_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = jsonDraft,
                    onValueChange = { jsonDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 6,
                    maxLines = 12
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { copyToClipboard(context, jsonDraft) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_copy_json))
                    }
                    Button(
                        onClick = {
                            val ok = app.importSettingsJson(jsonDraft).isSuccess
                            val msg = if (ok) R.string.msg_json_imported else R.string.msg_json_invalid
                            Toast.makeText(context, context.getString(msg), Toast.LENGTH_SHORT).show()
                            if (ok) {
                                showBackupRestoreSheet = false
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_import_json))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EthernetSubnetScannerSheet(
    app: EthernetBridgeApp,
    settings: EthernetBridgeSettings,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var discoveredDevices by remember { mutableStateOf<List<DiscoveredEthernetDevice>>(emptyList()) }

    fun triggerScan() {
        scanning = true
        scope.launch {
            val seedIp = settings.ethernetPeerAddress.ifBlank {
                settings.rules.firstOrNull()?.targetIp.orEmpty()
            }
            discoveredDevices = app.ethernetMonitor.scanEthernetSubnet(subnetSeedIp = seedIp)
            scanning = false
        }
    }

    LaunchedEffect(Unit) {
        triggerScan()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.scan_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.scan_sheet_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (scanning) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(vertical = 12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = stringResource(R.string.scan_in_progress),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            } else if (discoveredDevices.isEmpty()) {
                Text(
                    text = stringResource(R.string.scan_empty_result),
                    style = MaterialTheme.typography.bodySmall,
                    color = EthernetBrandColors.AmberWarning
                )
            } else {
                discoveredDevices.forEach { device ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CopyableTextRow(
                                text = device.ip,
                                copyValue = device.ip,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = stringResource(
                                    R.string.scan_device_ports_format,
                                    device.openPorts.joinToString(", ") { ":$it" }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = EthernetBrandColors.EmeraldActive
                            )
                            Button(
                                onClick = {
                                    app.applyDiscoveredDevice(device)
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.msg_device_rules_applied, device.ip),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_apply_discovered_device))
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
                OutlinedButton(
                    onClick = { triggerScan() },
                    enabled = !scanning,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_rescan))
                }
            }
        }
    }
}

@Composable
private fun CopyableTextRow(
    text: String,
    copyValue: String,
    color: Color
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.weight(1f)
        )
        if (copyValue.isNotBlank()) {
            IconButton(
                onClick = { copyToClipboard(context, copyValue) },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource(R.string.action_copy),
                    tint = color,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("bridge", text))
    Toast.makeText(context, context.getString(R.string.msg_copied_clipboard), Toast.LENGTH_SHORT).show()
}

@Composable
private fun KpiMetricCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    value: String,
    accent: Color
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SectionCard(
    icon: ImageVector,
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.48f))
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                                imageVector = icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
