package com.saltnote.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.saltnote.bridge.LanPeerInfoDto
import com.saltnote.bridge.WebDavConfigDto
import com.saltnote.ui.components.AutoSyncStatusPill
import com.saltnote.ui.components.LanPairingCodec
import com.saltnote.ui.components.LocalSaltCompactBottomBarInset
import com.saltnote.ui.components.SaltEnergyProgressBar
import com.saltnote.ui.components.SaltEnergySurface
import com.saltnote.ui.components.SaltFacetIcon
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.components.SaltLuminousOrb
import com.saltnote.ui.components.SaltQrCodeView
import com.saltnote.ui.components.SaltSectionHeader
import com.saltnote.ui.components.SaltTonalSection
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.platform.PlatformQrScannerDialog
import com.saltnote.ui.platform.copyTextToClipboard
import com.saltnote.ui.platform.exportMarkdownBackupWithPicker
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.readTextFromClipboard
import com.saltnote.ui.platform.supportsLiveCameraQrScan
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@Composable
fun SyncScreen(state: SaltAppState) {
    val strings = LocalSaltStrings.current
    val extColors = SaltTheme.colors
    var endpoint by remember(state.webDavConfig) { mutableStateOf(state.webDavConfig.endpoint) }
    var rootPath by remember(state.webDavConfig) { mutableStateOf(state.webDavConfig.rootPath) }
    var username by remember(state.webDavConfig) { mutableStateOf(state.webDavConfig.username) }
    var passwordInput by remember { mutableStateOf("") }
    var webDavEnabled by remember(state.webDavConfig) { mutableStateOf(state.webDavConfig.enabled) }

    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("47821") }
    var manualFp by remember { mutableStateOf("") }
    var manualPin by remember { mutableStateOf("") }
    var showManualConnect by remember { mutableStateOf(false) }
    var showQrScannerDialog by remember { mutableStateOf(false) }
    var pendingPairPeer by remember { mutableStateOf<LanPeerInfoDto?>(null) }
    var pairPinInput by remember { mutableStateOf("") }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val isCompactSync = maxWidth < 520.dp
        val compactBottomInset = LocalSaltCompactBottomBarInset.current
        Column(
            modifier = Modifier
                .widthIn(max = 860.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    start = if (isCompactSync) 14.dp else 24.dp,
                    end = if (isCompactSync) 14.dp else 24.dp,
                    top = if (isCompactSync) 14.dp else 20.dp,
                    bottom = 20.dp + compactBottomInset,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SaltFacetIcon(
                        icon = Icons.Rounded.CloudSync,
                        energy = extColors.energyCobalt,
                        containerSize = 36.dp,
                        iconSize = 19.dp,
                    )
                    Text(strings.syncTitle, style = MaterialTheme.typography.headlineMedium)
                }
                AutoSyncStatusPill(
                    status = state.autoSyncStatus,
                    onClick = { state.triggerManualAutoSync() },
                )
            }

            // Metered vs Wi-Fi Sync Guard Status Banner
            val bannerEnergy = if (state.isMeteredNetwork) extColors.energyAmber else extColors.energyEmerald
            Surface(
                color = bannerEnergy.soft,
                contentColor = bannerEnergy.onSoft,
                shape = SaltContours.Block,
                border = BorderStroke(1.dp, bannerEnergy.border),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SaltFacetIcon(
                        icon = if (state.isMeteredNetwork) Icons.Rounded.SignalCellularAlt else Icons.Rounded.Wifi,
                        energy = bannerEnergy,
                    )
                    Text(
                        text = if (state.isMeteredNetwork) {
                            strings.meteredNetworkWarning
                        } else {
                            strings.unmeteredNetworkBanner
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            // Section 0: Auto-Sync Policy
            SaltTonalSection {
                SaltSectionHeader(
                    icon = Icons.Rounded.Refresh,
                    title = strings.autoSyncSettingsTitle,
                    energy = extColors.energyMineral,
                )
                SyncPrefSwitchRow(
                    label = strings.lanAutoStartLabel,
                    checked = state.syncPrefs.lanAutoStart,
                    onCheckedChange = { state.saveSyncPrefs(state.syncPrefs.copy(lanAutoStart = it)) },
                )
                SyncPrefSwitchRow(
                    label = strings.autoSyncCaptureLabel,
                    checked = state.syncPrefs.autoSyncOnCapture,
                    onCheckedChange = { state.saveSyncPrefs(state.syncPrefs.copy(autoSyncOnCapture = it)) },
                )
                SyncPrefSwitchRow(
                    label = strings.autoSyncEditLabel,
                    checked = state.syncPrefs.autoSyncOnEdit,
                    onCheckedChange = { state.saveSyncPrefs(state.syncPrefs.copy(autoSyncOnEdit = it)) },
                )
                SyncPrefSwitchRow(
                    label = strings.autoSyncWebdavLabel,
                    checked = state.syncPrefs.autoSyncWebdav,
                    onCheckedChange = { state.saveSyncPrefs(state.syncPrefs.copy(autoSyncWebdav = it)) },
                )
                if (state.webDavConfig.enabled) {
                    SyncPrefSwitchRow(
                        label = strings.mirrorWebdavAfterLanLabel,
                        checked = state.syncPrefs.mirrorWebdavAfterLan,
                        onCheckedChange = { state.saveSyncPrefs(state.syncPrefs.copy(mirrorWebdavAfterLan = it)) },
                    )
                }
            }

            // Section 1: LAN Direct Sync & QR Pairing (Primary P2P Experience)
            SaltTonalSection {
                SaltSectionHeader(
                    icon = Icons.Rounded.Wifi,
                    title = strings.lanSyncTitle,
                    energy = extColors.energyCobalt,
                    trailing = {
                        Switch(
                            checked = state.lanNodeInfo != null,
                            onCheckedChange = { state.toggleLanP2p(it) },
                        )
                    },
                )

                state.lanNodeInfo?.let { node ->
                    val pairingUri = remember(node, state.deviceState.deviceName) {
                        LanPairingCodec.encode(
                            host = node.hostIp.ifBlank { "127.0.0.1" },
                            port = node.port,
                            fingerprint = node.fingerprint,
                            deviceName = state.deviceState.deviceName,
                            token = node.pairingToken,
                            deviceId = node.deviceId,
                        )
                    }

                    SaltEnergySurface(
                        modifier = Modifier.fillMaxWidth(),
                        energy = extColors.energyCobalt,
                        isEnergized = state.isSyncingLan,
                        isHighlighted = true,
                        shape = SaltContours.Block,
                        containerColor = extColors.surfaceSubtle,
                    ) {
                        val qrMeta: @Composable (Modifier) -> Unit = { metaModifier ->
                            Column(
                                modifier = metaModifier,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = strings.localQrTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "${strings.addressLabel}: ${node.hostIp.ifBlank { "…" }}:${node.port}",
                                    style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                )
                                Text(
                                    text = "${strings.fingerprintLabel}: ${node.fingerprint.take(24)}…",
                                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (node.pairingPin.isNotBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Surface(
                                            color = extColors.energyCobalt.soft,
                                            contentColor = extColors.energyCobalt.onSoft,
                                            shape = SaltContours.Badge,
                                        ) {
                                            Text(
                                                text = "${strings.pairingPinLabel}: ${node.pairingPin}",
                                                style = MaterialTheme.typography.labelLarge.saltTabularNums(),
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                        IconButton(
                                            onClick = { state.rotateLanPairingInfo() },
                                            modifier = Modifier.size(28.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Refresh,
                                                contentDescription = strings.refreshPinDesc,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    FilledTonalButton(
                                        shape = SaltContours.Control,
                                        onClick = {
                                            copyTextToClipboard(pairingUri)
                                            state.notifyMessage(strings.pairingCopiedToast)
                                        },
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.copyPairingCode)
                                    }
                                    Button(
                                        shape = SaltContours.Control,
                                        onClick = { showQrScannerDialog = true },
                                        enabled = !state.isSyncingLan,
                                    ) {
                                        Icon(Icons.Rounded.QrCodeScanner, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (supportsLiveCameraQrScan()) strings.scanPair else strings.importPairCode)
                                    }
                                }
                            }
                        }

                        if (isCompactSync) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                SaltQrCodeView(
                                    payload = pairingUri,
                                    size = 148.dp,
                                )
                                qrMeta(Modifier.fillMaxWidth())
                            }
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SaltQrCodeView(
                                    payload = pairingUri,
                                    size = 148.dp,
                                )
                                qrMeta(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Trusted mTLS Paired Devices Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            "${strings.pairedDevicesLabel} (${state.pairedPeers.size})",
                            style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                        )
                    }
                    if (state.lanNodeInfo != null) {
                        IconButton(onClick = { state.refreshLanPeers() }) {
                            Icon(Icons.Rounded.Refresh, strings.refreshDesc)
                        }
                    }
                }

                if (state.pairedPeers.isEmpty()) {
                    Text(
                        text = strings.noPairedDevicesHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.pairedPeers.forEach { paired ->
                        val livePeer = state.lanPeers.firstOrNull {
                            it.deviceId == paired.deviceId ||
                                it.certFingerprint.equals(paired.certFingerprint, ignoreCase = true)
                        }
                        val isOnline = livePeer != null
                        val presenceEnergy = if (isOnline) extColors.energyEmerald else extColors.energyMineral
                        val targetHost = livePeer?.host ?: paired.lastHost
                        val targetPort = livePeer?.port ?: paired.lastPort

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = SaltContours.Block,
                            color = extColors.surfaceSubtle,
                            border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                        ) {
                            val peerInfo: @Composable (Modifier) -> Unit = { infoMod ->
                                Row(
                                    modifier = infoMod,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SaltLuminousOrb(
                                        color = presenceEnergy.core,
                                        luminousColor = presenceEnergy.luminous,
                                        pulsing = false,
                                        size = 9.dp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        Icons.Rounded.Devices,
                                        null,
                                        tint = if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(paired.deviceName, style = MaterialTheme.typography.titleSmall)
                                            Surface(
                                                color = presenceEnergy.soft,
                                                contentColor = presenceEnergy.onSoft,
                                                shape = SaltContours.Control,
                                            ) {
                                                Text(
                                                    text = if (isOnline) strings.onlineLabel else strings.offlineLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                )
                                            }
                                            if (livePeer?.relayAvailable == true) {
                                                RelayBadge()
                                            }
                                        }
                                        Text(
                                            text = "$targetHost:$targetPort · ${strings.lastSyncPrefix}${formatUtcTimestamp(paired.lastSyncUtc)}",
                                            style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            val peerActions: @Composable () -> Unit = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Switch(
                                        checked = paired.autoSync,
                                        onCheckedChange = { state.setPairedPeerAutoSync(paired.deviceId, it) },
                                    )
                                    Button(
                                        shape = SaltContours.Control,
                                        onClick = {
                                            state.syncWithLanPeer(targetHost, targetPort, paired.certFingerprint)
                                        },
                                        enabled = !state.isSyncingLan && targetHost.isNotBlank(),
                                    ) {
                                        Text(strings.syncAction)
                                    }
                                    IconButton(
                                        onClick = { state.removePairedPeer(paired.deviceId) },
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = strings.unpairAction,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            if (isCompactSync) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    peerInfo(Modifier.fillMaxWidth())
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        peerActions()
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    peerInfo(Modifier.weight(1f))
                                    peerActions()
                                }
                            }
                        }
                    }
                }

                state.lanNodeInfo?.let {
                    val unpairedNearby = state.lanPeers.filter { !it.isPaired }
                    if (unpairedNearby.isNotEmpty()) {
                        SaltHairlineDivider()
                        Text(
                            "${strings.nearbyDevicesLabel} (${unpairedNearby.size})",
                            style = MaterialTheme.typography.titleSmall.saltTabularNums(),
                        )
                        unpairedNearby.forEach { peer ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Block,
                                color = extColors.surfaceSubtle,
                                border = BorderStroke(1.dp, extColors.cardBorderSubtle),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Devices, null)
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Text(peer.deviceName, style = MaterialTheme.typography.titleSmall)
                                            if (peer.relayAvailable) {
                                                RelayBadge()
                                            }
                                        }
                                        Text(
                                            text = "${peer.host}:${peer.port}",
                                            style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    FilledTonalButton(
                                        shape = SaltContours.Control,
                                        onClick = {
                                            pairPinInput = ""
                                            pendingPairPeer = peer
                                        },
                                        enabled = !state.isSyncingLan,
                                    ) {
                                        Text(strings.pairAction)
                                    }
                                }
                            }
                        }
                    }

                    SaltHairlineDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SaltContours.Chip)
                            .clickable { showManualConnect = !showManualConnect }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(strings.advancedManualConnect, style = MaterialTheme.typography.labelLarge)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilledTonalButton(
                                shape = SaltContours.Control,
                                onClick = {
                                    val clip = readTextFromClipboard().orEmpty()
                                    val parsed = LanPairingCodec.parse(clip)
                                    if (parsed != null) {
                                        manualHost = parsed.host
                                        manualPort = parsed.port.toString()
                                        manualFp = parsed.fingerprint
                                        if (parsed.token.isNotBlank()) {
                                            manualPin = parsed.token
                                        }
                                        showManualConnect = true
                                        state.notifyMessage(strings.clipboardFilledToast)
                                    } else {
                                        state.notifyMessage(strings.clipboardNoPairingUri)
                                    }
                                },
                            ) {
                                Icon(Icons.Rounded.ContentPaste, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.pastePairingUri)
                            }
                            Icon(
                                imageVector = if (showManualConnect) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                            )
                        }
                    }

                    AnimatedVisibility(visible = showManualConnect) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    shape = SaltContours.Control,
                                    value = manualHost,
                                    textStyle = MaterialTheme.typography.bodyLarge.saltTabularNums(),
                                    onValueChange = { manualHost = it },
                                    label = { Text(strings.ipAddressLabel) },
                                    placeholder = { Text("192.168.1.100") },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                                OutlinedTextField(
                                    shape = SaltContours.Control,
                                    value = manualPort,
                                    textStyle = MaterialTheme.typography.bodyLarge.saltTabularNums(),
                                    onValueChange = { manualPort = it },
                                    label = { Text(strings.portLabel) },
                                    singleLine = true,
                                    modifier = Modifier.width(110.dp),
                                )
                            }
                            OutlinedTextField(
                                shape = SaltContours.Control,
                                value = manualFp,
                                onValueChange = { manualFp = it },
                                label = { Text(strings.peerFingerprintLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                shape = SaltContours.Control,
                                value = manualPin,
                                textStyle = MaterialTheme.typography.bodyLarge.saltTabularNums(),
                                onValueChange = { manualPin = it },
                                label = { Text(strings.enterPinLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            FilledTonalButton(
                                shape = SaltContours.Control,
                                onClick = {
                                    val p = manualPort.toIntOrNull()
                                    if (p != null && p in 1..65535 && manualHost.isNotBlank() && manualFp.isNotBlank()) {
                                        if (manualPin.isNotBlank()) {
                                            state.pairWithLanPeer(manualHost.trim(), p, manualFp.trim(), manualPin.trim())
                                        } else {
                                            state.syncWithLanPeer(manualHost.trim(), p, manualFp.trim())
                                        }
                                    }
                                },
                                enabled = !state.isSyncingLan,
                            ) {
                                Text(if (manualPin.isNotBlank()) strings.pairAndSyncAction else strings.connectAndSync)
                            }
                        }
                    }
                }
            }

            // Section 2: WebDAV Cloud Roaming
            SaltTonalSection {
                SaltSectionHeader(
                    icon = Icons.Rounded.CloudSync,
                    title = strings.webdavSync,
                    energy = extColors.energyEmerald,
                    trailing = {
                        Switch(checked = webDavEnabled, onCheckedChange = { webDavEnabled = it })
                    },
                )

                if (state.isSyncingWebDav) {
                    SaltEnergyProgressBar(Modifier.progressSemantics(), energy = extColors.energyEmerald, height = 3.dp)
                }
                OutlinedTextField(
                    shape = SaltContours.Control,
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = { Text(strings.serverUrlLabel) },
                    placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        shape = SaltContours.Control,
                        value = rootPath,
                        onValueChange = { rootPath = it },
                        label = { Text(strings.remoteDirLabel) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        shape = SaltContours.Control,
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(strings.usernameLabel) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                val hasSaved = state.client.secretVault.hasSecret(state.webDavConfig.passwordKeyRef)
                OutlinedTextField(
                    shape = SaltContours.Control,
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = { Text(strings.passwordLabel) },
                    placeholder = if (hasSaved) {
                        { Text(strings.savedPlaceholder) }
                    } else {
                        null
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                val normalizedRoot = rootPath.trim().ifEmpty { "/SaltNoteVault" }
                val savedRoot = state.webDavConfig.rootPath.trim().ifEmpty { "/SaltNoteVault" }
                val webDavFormDirty = endpoint.trim() != state.webDavConfig.endpoint.trim() ||
                    normalizedRoot != savedRoot ||
                    username.trim() != state.webDavConfig.username.trim() ||
                    webDavEnabled != state.webDavConfig.enabled ||
                    passwordInput.isNotBlank()

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        shape = SaltContours.Control,
                        onClick = {
                            state.saveWebDavConfig(
                                WebDavConfigDto(
                                    endpoint = endpoint.trim(),
                                    rootPath = normalizedRoot,
                                    username = username.trim(),
                                    passwordKeyRef = "vault://webdav_password",
                                    enabled = webDavEnabled,
                                ),
                                optionalPassword = passwordInput.takeIf { it.isNotBlank() },
                                onSuccess = { passwordInput = "" },
                            )
                        },
                    ) { Text(strings.saveConfig) }

                    Button(
                        shape = SaltContours.Control,
                        onClick = { state.triggerWebDavSync() },
                        enabled = !state.isSyncingWebDav && state.webDavConfig.enabled && !webDavFormDirty,
                    ) {
                        Text(strings.syncNow)
                    }
                }

                state.lastSyncReport?.let { r ->
                    val hasErrors = r.errors.isNotEmpty()
                    val reportEnergy = if (hasErrors) extColors.energyCoral else extColors.energyEmerald
                    Surface(
                        color = reportEnergy.soft,
                        contentColor = reportEnergy.onSoft,
                        shape = SaltContours.Control,
                        border = BorderStroke(1.dp, reportEnergy.border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "${strings.lastSyncPrefix}${strings.uploadedLabel} ${r.uploadedDeltas} · ${strings.downloadedLabel} ${r.downloadedDeltas}",
                                style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                            )
                            if (r.deferredAssets > 0) {
                                Text(
                                    text = "${strings.deferredAssetsPrefix}${r.deferredAssets}",
                                    style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            if (hasErrors) {
                                r.errors.take(3).forEach { errMsg ->
                                    Text(
                                        text = "${strings.syncFailedPrefix}$errMsg",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = extColors.energyCoral.onSoft,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: Full Encrypted Backup, Remote Compatibility & Markdown Export
            SaltTonalSection {
                val rec = strings.v10RcStrings.recovery
                SaltSectionHeader(
                    icon = Icons.Rounded.Archive,
                    title = rec.fullBackupSectionTitle,
                    energy = extColors.energyCobalt,
                )
                val lastBackupLabel = state.maintenanceState.lastVerifiedBackupUtc?.let(::formatUtcTimestamp)
                    ?: rec.neverBackedUpLabel
                val lastSyncLabel = state.autoSyncStatus.lastSyncedUtcMs.takeIf { it > 0L }?.let(::formatUtcTimestamp) ?: "-"
                Text(
                    text = "${rec.lastVerifiedBackupLabel}: $lastBackupLabel · ${rec.lastSyncTimeLabel}: $lastSyncLabel",
                    style = MaterialTheme.typography.bodySmall.saltTabularNums(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        shape = SaltContours.Control,
                        onClick = { state.showFullBackupDialog = true },
                    ) { Text(rec.createFullBackupAction) }
                    FilledTonalButton(
                        shape = SaltContours.Control,
                        onClick = { state.showRecoveryWizardDialog = true },
                    ) { Text(rec.restoreFromBackupAction) }
                    OutlinedButton(
                        shape = SaltContours.Control,
                        onClick = {
                            state.maintenanceState.checkWebDavRemoteCompatibility(
                                okToast = rec.remoteCompatOkToast,
                                legacyToast = rec.remoteLegacyWarning,
                            )
                        },
                    ) { Text(rec.checkRemoteCompatAction) }
                }
                state.maintenanceState.remoteCompatReport?.let { remote ->
                    Text(
                        text = "${remote.status.name}: ${remote.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SaltTonalSection {
                SaltSectionHeader(
                    icon = Icons.Rounded.Archive,
                    title = strings.exportMarkdownBackup,
                    energy = extColors.energyAmber,
                    trailing = {
                        FilledTonalButton(
                            shape = SaltContours.Control,
                            onClick = {
                                exportMarkdownBackupWithPicker(
                                    client = state.client,
                                    initialPath = state.client.vaultPath,
                                    strings = strings,
                                    onResult = { msg -> state.notifyMessage(msg) },
                                )
                            },
                        ) { Text(strings.exportLabel) }
                    },
                )
                Text(
                    text = strings.v08BetaStrings.markdownExportStudyNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showQrScannerDialog) {
        PlatformQrScannerDialog(
            onScanned = { payload ->
                showQrScannerDialog = false
                state.connectFromPairingPayload(payload)
            },
            onDismiss = { showQrScannerDialog = false },
        )
    }

    pendingPairPeer?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingPairPeer = null },
            shape = SaltContours.Dialog,
            title = { Text(strings.enterPinDialogTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${target.deviceName} (${target.host}:${target.port})",
                        style = MaterialTheme.typography.bodyMedium.saltTabularNums(),
                    )
                    OutlinedTextField(
                        shape = SaltContours.Control,
                        value = pairPinInput,
                        textStyle = MaterialTheme.typography.bodyLarge.saltTabularNums(),
                        onValueChange = { pairPinInput = it },
                        label = { Text(strings.enterPinLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    shape = SaltContours.Control,
                    onClick = {
                        val secret = pairPinInput.trim()
                        pendingPairPeer = null
                        if (secret.isNotEmpty()) {
                            state.pairWithLanPeer(target.host, target.port, target.certFingerprint, secret)
                        }
                    },
                    enabled = pairPinInput.trim().length >= 6 && !state.isSyncingLan,
                ) { Text(strings.pairAndSyncAction) }
            },
            dismissButton = {
                TextButton(onClick = { pendingPairPeer = null }, shape = SaltContours.Control) { Text(strings.cancel) }
            },
        )
    }
}

@Composable
private fun RelayBadge() {
    val energy = SaltTheme.colors.energyAmber
    Surface(
        color = energy.soft,
        contentColor = energy.onSoft,
        shape = SaltContours.Control,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(12.dp))
            Text(LocalSaltStrings.current.relayBadgeLabel, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SyncPrefSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
