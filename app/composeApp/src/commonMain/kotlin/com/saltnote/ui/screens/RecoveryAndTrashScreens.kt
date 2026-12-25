package com.saltnote.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.saltnote.bridge.*
import com.saltnote.ui.components.SaltHairlineDivider
import com.saltnote.ui.i18n.LocalSaltStrings
import com.saltnote.ui.i18n.RecoveryStrings
import com.saltnote.ui.platform.copyTextToClipboard
import com.saltnote.ui.platform.formatUtcTimestamp
import com.saltnote.ui.platform.pickBackupArchivePath
import com.saltnote.ui.platform.pickBackupSavePath
import com.saltnote.ui.platform.pickRestoreTargetDir
import com.saltnote.ui.state.SaltAppState
import com.saltnote.ui.theme.SaltContours
import com.saltnote.ui.theme.SaltTheme
import com.saltnote.ui.theme.saltTabularNums

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val r = strings.v10RcStrings.recovery
    val mState = state.maintenanceState

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            shape = SaltContours.Dialog,
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text("${r.trashTitle} (${mState.trashItems.size})") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.close)
                        }
                    },
                )
                SaltHairlineDivider()
                mState.lastTrashRestoreResult?.takeIf { it.needsLocalRebind }?.let {
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        shape = SaltContours.Block,
                        color = SaltTheme.colors.energyAmber.soft,
                    ) {
                        Text(
                            r.needsLocalRebindHint,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = SaltTheme.colors.energyAmber.onSoft,
                        )
                    }
                }
                mState.errorMessage?.let { err ->
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                if (mState.trashItems.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(r.trashEmptyHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(mState.trashItems, key = { "${it.targetKind}:${it.pageId}:${it.objectId}" }) { item ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Block,
                                color = SaltTheme.colors.card,
                                border = BorderStroke(1.dp, SaltTheme.colors.divider),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(
                                            item.title.ifBlank { item.objectId },
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${item.targetKind.name} · ${formatUtcTimestamp(item.deletedAtUtc)} · links: ${item.linkedCount}",
                                            style = MaterialTheme.typography.labelSmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                                            color = SaltTheme.colors.secondary,
                                        )
                                        if (item.parentPageDeleted) {
                                            Text(
                                                r.parentDeletedBadge,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SaltTheme.colors.energyAmber.core,
                                            )
                                        }
                                    }
                                    FilledTonalButton(
                                        enabled = !mState.isBusy,
                                        onClick = { mState.restoreTrashItem(item, r.restoredRenamedToast) },
                                        shape = SaltContours.Control,
                                    ) {
                                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.size(4.dp))
                                        Text(r.restoreItemAction)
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VersionHistoryDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val r = strings.v10RcStrings.recovery
    val mState = state.maintenanceState
    val pageId = mState.historyPageId ?: state.activePage?.meta?.pageId
    var pendingInPlaceVersionId by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            shape = SaltContours.Dialog,
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(Modifier.fillMaxSize()) {
                TopAppBar(
                    title = { Text("${r.versionHistoryTitle} (${mState.historyEntries.size})") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = strings.close)
                        }
                    },
                    actions = {
                        if (pageId != null) {
                            FilledTonalButton(
                                enabled = !mState.isBusy,
                                onClick = { mState.pinCurrentPageSnapshot(pageId) },
                                shape = SaltContours.Control,
                            ) {
                                Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(r.pinSnapshotAction)
                            }
                        }
                    },
                )
                SaltHairlineDivider()

                mState.errorMessage?.let { err ->
                    Text(
                        err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                if (mState.historyEntries.isEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(r.versionHistoryEmptyHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        mState.historyEntries.forEach { entry ->
                            Surface(
                                onClick = { mState.previewDiff(entry.versionId) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Block,
                                color = if (mState.selectedDiff?.versionId == entry.versionId) {
                                    SaltTheme.colors.selected
                                } else {
                                    SaltTheme.colors.card
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (mState.selectedDiff?.versionId == entry.versionId) {
                                        SaltTheme.colors.energyCobalt.border
                                    } else {
                                        SaltTheme.colors.divider
                                    },
                                ),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = entry.label?.takeIf { it.isNotBlank() } ?: versionReasonLabel(entry.reason, r),
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            formatUtcTimestamp(entry.createdAtUtc),
                                            style = MaterialTheme.typography.labelSmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                                            color = SaltTheme.colors.secondary,
                                        )
                                        IconButton(onClick = { mState.togglePinVersion(entry.versionId, !entry.pinned) }) {
                                            Icon(
                                                Icons.Rounded.PushPin,
                                                contentDescription = if (entry.pinned) r.unpinSnapshotAction else r.pinSnapshotAction,
                                                tint = if (entry.pinned) SaltTheme.colors.energyCobalt.core else MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            enabled = !mState.isBusy,
                                            onClick = {
                                                mState.restoreVersion(entry.versionId, VersionRestoreModeDto.RestoreAsCopy) { res ->
                                                    res.newPageId?.let { state.openPage(it) }
                                                    onDismiss()
                                                }
                                            },
                                            shape = SaltContours.Control,
                                        ) { Text(r.restoreAsCopyAction) }
                                        OutlinedButton(
                                            enabled = !mState.isBusy,
                                            onClick = { pendingInPlaceVersionId = entry.versionId },
                                            shape = SaltContours.Control,
                                        ) { Text(r.restoreInPlaceAction) }
                                    }
                                }
                            }
                        }

                        // Diff preview pane
                        mState.selectedDiff?.let { diff ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = SaltContours.Block,
                                color = SaltTheme.colors.card,
                                border = BorderStroke(1.dp, SaltTheme.colors.divider),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "${diff.beforeSummary} -> ${diff.afterSummary}",
                                        style = MaterialTheme.typography.labelMedium.saltTabularNums(),
                                        color = SaltTheme.colors.secondary,
                                    )
                                    diff.lines.take(80).forEach { line ->
                                        val prefix = when (line.kind) {
                                            "added" -> "+ "
                                            "removed" -> "- "
                                            else -> "  "
                                        }
                                        val tint = when (line.kind) {
                                            "added" -> SaltTheme.colors.energyEmerald.core
                                            "removed" -> SaltTheme.colors.energyCoral.core
                                            else -> SaltTheme.colors.body
                                        }
                                        Text(
                                            "$prefix${line.text}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = SaltTheme.fonts.mono),
                                            color = tint,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingInPlaceVersionId?.let { versionId ->
        AlertDialog(
            onDismissRequest = { pendingInPlaceVersionId = null },
            shape = SaltContours.Dialog,
            title = { Text(r.restoreInPlaceConfirmTitle) },
            text = { Text(r.restoreInPlaceConfirmBody) },
            confirmButton = {
                Button(
                    onClick = {
                        pendingInPlaceVersionId = null
                        mState.restoreVersion(
                            versionId = versionId,
                            mode = VersionRestoreModeDto.RestoreInPlace,
                            expectedCurrentHash = mState.selectedDiff
                                ?.takeIf { it.versionId == versionId }
                                ?.currentContentHash,
                        ) {
                            onDismiss()
                        }
                    },
                    shape = SaltContours.Control,
                ) { Text(r.restoreInPlaceAction) }
            },
            dismissButton = {
                TextButton(onClick = { pendingInPlaceVersionId = null }, shape = SaltContours.Control) {
                    Text(strings.cancel)
                }
            },
        )
    }
}

private fun versionReasonLabel(reason: VersionSnapshotReasonDto, r: RecoveryStrings): String = when (reason) {
    VersionSnapshotReasonDto.AutoPeriodic -> r.reasonAutoPeriodic
    VersionSnapshotReasonDto.PreDelete -> r.reasonPreDelete
    VersionSnapshotReasonDto.PreRestore -> r.reasonPreRestore
    VersionSnapshotReasonDto.ManualPin -> r.reasonManualPin
    else -> reason.name
}

@Composable
fun FullBackupDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val r = strings.v10RcStrings.recovery
    val mState = state.maintenanceState

    var encrypt by remember { mutableStateOf(true) }
    var passphrase by remember { mutableStateOf("") }
    var confirmPass by remember { mutableStateOf("") }
    val mismatch = encrypt && passphrase != confirmPass
    val canStart = !mState.isBusy && (!encrypt || (passphrase.isNotEmpty() && !mismatch))

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(r.createFullBackupAction) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                    Text(r.encryptBackupToggle, style = MaterialTheme.typography.bodyMedium)
                }
                if (encrypt) {
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(r.passphraseLabel) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = confirmPass,
                        onValueChange = { confirmPass = it },
                        label = { Text(r.confirmPassphraseLabel) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        isError = mismatch,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (mismatch) {
                        Text(r.passphraseMismatchError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    }
                    Surface(shape = SaltContours.Block, color = SaltTheme.colors.energyAmber.soft) {
                        Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = SaltTheme.colors.energyAmber.core, modifier = Modifier.size(18.dp))
                            Text(r.passphraseWarning, style = MaterialTheme.typography.bodySmall, color = SaltTheme.colors.energyAmber.onSoft)
                        }
                    }
                }
                mState.lastBackupResult?.let { res ->
                    Surface(shape = SaltContours.Block, color = SaltTheme.colors.energyEmerald.soft, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${res.status.name} · ${res.manifest.pageCount} pages · ${res.manifest.assetCount} assets",
                                style = MaterialTheme.typography.labelLarge.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                                color = SaltTheme.colors.energyEmerald.onSoft,
                            )
                            Text(
                                "SHA-256: ${res.archiveSha256.take(16)}…",
                                style = MaterialTheme.typography.labelSmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                                color = SaltTheme.colors.energyEmerald.onSoft,
                            )
                        }
                    }
                }
                mState.errorMessage?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = canStart,
                shape = SaltContours.Control,
                onClick = {
                    pickBackupSavePath(
                        initialDir = state.client.vaultPath,
                        suggestedName = "saltnote-backup.saltbackup",
                        strings = strings,
                        onPicked = { pathOrUri ->
                            mState.createFullBackup(
                                targetPathOrUri = pathOrUri,
                                encrypt = encrypt,
                                passphrase = passphrase.takeIf { encrypt },
                                verifiedToast = r.backupCreatedToast,
                                pendingToast = r.backupPendingVerifyNotice,
                            )
                        },
                        onError = state::notifyMessage,
                    )
                },
            ) { Text(r.createFullBackupAction) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Control) { Text(strings.close) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StandaloneRecoveryDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val r = strings.v10RcStrings.recovery
    val mState = state.maintenanceState
    var passphrase by remember { mutableStateOf("") }

    val handleDismiss = {
        mState.clearStagedRestore()
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = handleDismiss,
        shape = SaltContours.Dialog,
        title = { Text(r.recoveryWizardTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        pickBackupArchivePath(
                            initialDir = state.client.vaultPath,
                            strings = strings,
                            onPicked = { mState.selectedArchivePath = it },
                            onError = state::notifyMessage,
                        )
                    },
                    shape = SaltContours.Control,
                ) { Text(r.selectArchiveAction) }
                mState.selectedArchivePath?.let { path ->
                    Text(path, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                OutlinedTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = { Text(r.passphraseLabel) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        enabled = !mState.isBusy && !mState.selectedArchivePath.isNullOrBlank(),
                        onClick = {
                            mState.verifyBackupArchive(mState.selectedArchivePath!!, passphrase, r.backupVerifiedToast)
                        },
                        shape = SaltContours.Control,
                    ) { Text(r.verifyBackupAction) }
                    FilledTonalButton(
                        enabled = !mState.isBusy && !mState.selectedArchivePath.isNullOrBlank(),
                        onClick = {
                            mState.stageRestoreArchive(mState.selectedArchivePath!!, passphrase)
                        },
                        shape = SaltContours.Control,
                    ) { Text(r.stageAndVerifyAction) }
                }
                mState.verifiedArchive?.let { verified ->
                    Surface(
                        shape = SaltContours.Block,
                        color = SaltTheme.colors.card,
                        border = BorderStroke(1.dp, SaltTheme.colors.divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "v${verified.manifest.formatVersion} · ${verified.manifest.pageCount} pages · ${verified.manifest.assetCount} assets · history ${verified.manifest.historyEntryCount}",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                        )
                    }
                }
                mState.stagedRestore?.let { staged ->
                    Surface(shape = SaltContours.Block, color = SaltTheme.colors.energyEmerald.soft, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = SaltTheme.colors.energyEmerald.core, modifier = Modifier.size(18.dp))
                                Text(r.coldReopenVerifiedBadge, style = MaterialTheme.typography.labelLarge, color = SaltTheme.colors.energyEmerald.onSoft)
                            }
                            Text(r.syncDisabledAfterRestoreHint, style = MaterialTheme.typography.bodySmall, color = SaltTheme.colors.energyEmerald.onSoft)
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            pickRestoreTargetDir(
                                initialDir = state.client.vaultPath,
                                strings = strings,
                                onPicked = { mState.selectedRestoreTargetDir = it },
                                onError = state::notifyMessage,
                            )
                        },
                        shape = SaltContours.Control,
                    ) { Text(r.selectRestoreDirAction) }
                    mState.selectedRestoreTargetDir?.let { dir ->
                        Text(dir, style = MaterialTheme.typography.bodySmall)
                    }
                }
                mState.errorMessage?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            if (mState.stagedRestore != null && !mState.selectedRestoreTargetDir.isNullOrBlank()) {
                Button(
                    enabled = !mState.isBusy,
                    shape = SaltContours.Control,
                    onClick = {
                        mState.activateStagedRestore(
                            finalDir = mState.selectedRestoreTargetDir!!,
                            onActivated = onDismiss,
                        )
                    },
                ) { Text(r.activateRestoredVaultAction) }
            }
        },
        dismissButton = {
            TextButton(onClick = handleDismiss, shape = SaltContours.Control) { Text(strings.close) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultCheckAndDiagnosticsDialog(
    state: SaltAppState,
    onDismiss: () -> Unit,
) {
    val strings = LocalSaltStrings.current
    val r = strings.v10RcStrings.recovery
    val mState = state.maintenanceState
    val report = mState.vaultCheckReport
    val diag = mState.diagnosticReport

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = SaltContours.Dialog,
        title = { Text(r.vaultCheckTitle) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        enabled = !mState.isBusy,
                        onClick = { mState.runVaultCheck(VaultCheckScopeDto.Quick) },
                        shape = SaltContours.Control,
                    ) { Text(r.runQuickCheckAction) }
                    FilledTonalButton(
                        enabled = !mState.isBusy,
                        onClick = { mState.runVaultCheck(VaultCheckScopeDto.Full) },
                        shape = SaltContours.Control,
                    ) { Text(r.runFullCheckAction) }
                    OutlinedButton(
                        enabled = !mState.isBusy,
                        onClick = mState::rebuildDerivedIndexes,
                        shape = SaltContours.Control,
                    ) { Text(r.rebuildIndexesAction) }
                    OutlinedButton(
                        enabled = !mState.isBusy,
                        onClick = mState::generateDiagnostics,
                        shape = SaltContours.Control,
                    ) { Text(r.diagnosticsAction) }
                }

                if (report != null) {
                    val healthy = report.issues.none { it.severity == VaultCheckSeverityDto.Error }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = SaltContours.Block,
                        color = if (healthy) SaltTheme.colors.energyEmerald.soft else SaltTheme.colors.energyCoral.soft,
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    if (healthy) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    if (healthy) r.vaultHealthyBadge else "${report.issues.size} issues",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            Text(
                                "Format v${report.vaultFormatVersion} · Pending deltas: ${report.pendingSyncDeltas} · Missing assets: ${report.missingAssets.size}",
                                style = MaterialTheme.typography.bodySmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                            )
                            report.issues.forEach { issue ->
                                Text("• [${issue.severity.name}] ${issue.code}: ${issue.message}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                if (diag != null) {
                    val diagSummary = buildString {
                        appendLine("correlation_id=${diag.correlationId}")
                        appendLine("app_version=${diag.appVersion}")
                        appendLine("vault_format=v${diag.vaultFormatVersion}")
                        appendLine("pages=${diag.activePageCount}/${diag.pageCount} (deleted=${diag.deletedPageCount})")
                        appendLine("cards=${diag.cardCount}, assets=${diag.assetCount}")
                        appendLine("error_codes=${diag.errorCodes.joinToString(",")}")
                    }
                    Surface(
                        shape = SaltContours.Block,
                        color = SaltTheme.colors.card,
                        border = BorderStroke(1.dp, SaltTheme.colors.divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(r.diagnosticsTitle, style = MaterialTheme.typography.labelLarge)
                            }
                            Text(r.diagnosticsPrivacyNotice, style = MaterialTheme.typography.bodySmall, color = SaltTheme.colors.secondary)
                            Text(
                                diagSummary.trim(),
                                style = MaterialTheme.typography.bodySmall.saltTabularNums().copy(fontFamily = SaltTheme.fonts.mono),
                            )
                            TextButton(
                                onClick = {
                                    copyTextToClipboard(diagSummary)
                                    state.notifyMessage(strings.v05BetaStrings.pathCopiedToast)
                                },
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text(r.copyDiagnosticsAction)
                            }
                        }
                    }
                }
                mState.errorMessage?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, shape = SaltContours.Control) { Text(strings.close) }
        },
    )
}
