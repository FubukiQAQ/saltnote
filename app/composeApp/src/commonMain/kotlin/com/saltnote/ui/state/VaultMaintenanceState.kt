package com.saltnote.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.saltnote.bridge.*
import com.saltnote.ui.platform.defaultStagingParentDir
import com.saltnote.ui.platform.deleteTempFileQuietly
import com.saltnote.ui.platform.finalizeBackupSaveTarget
import com.saltnote.ui.platform.prepareBackupArchiveForRead
import com.saltnote.ui.platform.writeTempFileBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VaultMaintenanceState internal constructor(
    private val scope: CoroutineScope,
    private var clientProvider: () -> SaltNoteClient,
    private val deviceName: String,
    private val flushBeforeMaintenance: suspend () -> Boolean,
    private val onSwitchToRestoredVault: (String) -> Unit,
    private val onNotify: (String) -> Unit,
    private val onVaultMutated: () -> Unit,
) {
    // Trash
    var trashItems by mutableStateOf<List<TrashItemSummaryDto>>(emptyList())
        private set
    var lastTrashRestoreResult by mutableStateOf<RestoreDeletedResultDto?>(null)
        private set

    // Version History
    var historyPageId by mutableStateOf<String?>(null)
        private set
    var historyEntries by mutableStateOf<List<VersionHistoryEntryDto>>(emptyList())
        private set
    var selectedDiff by mutableStateOf<VersionDiffPreviewDto?>(null)
        private set
    var lastVersionRestore by mutableStateOf<VersionRestoreResultDto?>(null)
        private set

    // Backup & Restore
    private var activeRecoveryClient: VaultRecoveryClient? = null
    private var stagedArchiveTempPath: String? = null
    var lastBackupResult by mutableStateOf<BackupResultDto?>(null)
        private set
    var lastVerifiedBackupUtc by mutableStateOf<Long?>(null)
        private set
    var verifiedArchive by mutableStateOf<BackupVerifyResultDto?>(null)
        private set
    var stagedRestore by mutableStateOf<RestoreStageResultDto?>(null)
        private set
    var selectedArchivePath by mutableStateOf<String?>(null)
    var selectedRestoreTargetDir by mutableStateOf<String?>(null)

    // Health check, diagnostics & WebDAV compat
    var vaultCheckReport by mutableStateOf<VaultCheckReportDto?>(null)
        private set
    var diagnosticReport by mutableStateOf<DiagnosticReportDto?>(null)
        private set
    var remoteCompatReport by mutableStateOf<WebDavRemoteCheckResultDto?>(null)
        private set

    var isBusy by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    internal fun rebindClient(provider: () -> SaltNoteClient) {
        clearStagedRestore()
        clientProvider = provider
        trashItems = emptyList()
        lastTrashRestoreResult = null
        historyPageId = null
        historyEntries = emptyList()
        selectedDiff = null
        lastVersionRestore = null
        vaultCheckReport = null
        diagnosticReport = null
        remoteCompatReport = null
        errorMessage = null
    }

    fun refreshTrash() {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.listTrash() }
            }.onSuccess {
                trashItems = it
                errorMessage = null
            }.onFailure { err ->
                errorMessage = err.message
            }
        }
    }

    fun restoreTrashItem(item: TrashItemSummaryDto, renamedToastPrefix: String) {
        val client = clientProvider()
        isBusy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val res = client.restoreDeleted(
                        targetKind = item.targetKind,
                        pageId = item.pageId,
                        objectId = item.objectId,
                        observedDeletionIds = item.activeDeletionIds,
                    )
                    client.flushDeltas()
                    res
                }
            }.onSuccess { res ->
                lastTrashRestoreResult = res
                isBusy = false
                if (!res.renamedTitle.isNullOrBlank()) {
                    onNotify("$renamedToastPrefix: ${res.renamedTitle}")
                }
                onVaultMutated()
                refreshTrash()
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Restore failed")
            }
        }
    }

    fun loadVersionHistory(pageId: String) {
        historyPageId = pageId
        selectedDiff = null
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.listVersions(pageId) }
            }.onSuccess {
                historyEntries = it
                errorMessage = null
            }.onFailure { err ->
                errorMessage = err.message
            }
        }
    }

    fun pinCurrentPageSnapshot(pageId: String, label: String? = null) {
        val client = clientProvider()
        isBusy = true
        scope.launch {
            flushBeforeMaintenance()
            runCatching {
                withContext(Dispatchers.IO) {
                    client.recordVersionSnapshot(
                        pageId = pageId,
                        objectKind = VersionObjectKindDto.Page,
                        objectId = pageId,
                        reason = VersionSnapshotReasonDto.ManualPin,
                        label = label,
                        pin = true,
                    )
                }
            }.onSuccess {
                isBusy = false
                loadVersionHistory(pageId)
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Failed to pin snapshot")
            }
        }
    }

    fun previewDiff(versionId: String) {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.previewVersionDiff(versionId) }
            }.onSuccess {
                selectedDiff = it
                errorMessage = null
            }.onFailure { err ->
                errorMessage = err.message
                onNotify(err.message ?: "Failed to compute diff")
            }
        }
    }

    fun restoreVersion(
        versionId: String,
        mode: VersionRestoreModeDto,
        expectedCurrentHash: String? = null,
        onRestored: (VersionRestoreResultDto) -> Unit = {},
    ) {
        val client = clientProvider()
        isBusy = true
        scope.launch {
            flushBeforeMaintenance()
            runCatching {
                withContext(Dispatchers.IO) {
                    val res = client.restoreVersion(versionId, mode, expectedCurrentHash)
                    client.flushDeltas()
                    res
                }
            }.onSuccess { res ->
                lastVersionRestore = res
                isBusy = false
                onVaultMutated()
                historyPageId?.let { loadVersionHistory(it) }
                onRestored(res)
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Version restore failed")
            }
        }
    }

    fun togglePinVersion(versionId: String, pinned: Boolean) {
        val client = clientProvider()
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.pinVersion(versionId, pinned) }
            }.onSuccess {
                historyPageId?.let { loadVersionHistory(it) }
            }.onFailure { err ->
                onNotify(err.message ?: "Failed to update pin")
            }
        }
    }

    fun createFullBackup(
        targetPathOrUri: String,
        encrypt: Boolean,
        passphrase: String?,
        includeLocalLinkIds: List<String> = emptyList(),
        allowIncompleteRescue: Boolean = false,
        verifiedToast: String,
        pendingToast: String,
    ) {
        val client = clientProvider()
        isBusy = true
        errorMessage = null
        scope.launch {
            if (!flushBeforeMaintenance()) {
                isBusy = false
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    val isSaf = targetPathOrUri.startsWith("content://")
                    val destPath = if (isSaf) {
                        writeTempFileBytes("saltnote_bk_", ".saltbackup", ByteArray(0))
                    } else {
                        targetPathOrUri
                    }
                    try {
                        val result = client.createBackup(
                            destinationPath = destPath,
                            options = BackupOptionsDto(
                                encrypt = encrypt,
                                compress = true,
                                includeLocalLinkMaterialIds = includeLocalLinkIds,
                                allowIncompleteRescue = allowIncompleteRescue,
                            ),
                            passphrase = if (encrypt) passphrase else null,
                        )
                        val finalStatus = if (isSaf) {
                            finalizeBackupSaveTarget(destPath, targetPathOrUri, result.archiveSha256)
                        } else {
                            result.status
                        }
                        result.copy(
                            archivePath = targetPathOrUri,
                            status = finalStatus,
                        )
                    } finally {
                        if (isSaf) deleteTempFileQuietly(destPath)
                    }
                }
            }.onSuccess { res ->
                lastBackupResult = res
                if (res.status == BackupVerificationStatusDto.Verified) {
                    lastVerifiedBackupUtc = res.verifiedAtUtc ?: res.manifest.createdAtUtc
                    onNotify(verifiedToast)
                } else {
                    onNotify(pendingToast)
                }
                isBusy = false
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Backup failed")
            }
        }
    }

    fun verifyBackupArchive(
        archivePathOrUri: String,
        passphrase: String?,
        verifiedToast: String,
    ) {
        isBusy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val prepared = prepareBackupArchiveForRead(archivePathOrUri)
                        ?: error("Cannot access backup archive")
                    try {
                        openVaultRecoveryClient().use { recovery ->
                            recovery.verifyBackup(prepared.first, passphrase?.takeIf { it.isNotEmpty() })
                        }
                    } finally {
                        if (prepared.second) deleteTempFileQuietly(prepared.first)
                    }
                }
            }.onSuccess { result ->
                verifiedArchive = result
                selectedArchivePath = archivePathOrUri
                isBusy = false
                onNotify(verifiedToast)
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Backup verification failed")
            }
        }
    }

    fun clearStagedRestore() {
        val oldClient = activeRecoveryClient
        val oldTemp = stagedArchiveTempPath
        activeRecoveryClient = null
        stagedArchiveTempPath = null
        stagedRestore = null
        if (oldClient != null || oldTemp != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { oldClient?.close() }
                oldTemp?.let { deleteTempFileQuietly(it) }
            }
        }
    }

    internal fun clearStagedRestoreBlocking() {
        val oldClient = activeRecoveryClient
        val oldTemp = stagedArchiveTempPath
        activeRecoveryClient = null
        stagedArchiveTempPath = null
        stagedRestore = null
        runCatching { oldClient?.close() }
        oldTemp?.let { deleteTempFileQuietly(it) }
    }

    fun stageRestoreArchive(
        archivePathOrUri: String,
        passphrase: String?,
    ) {
        val currentVault = clientProvider().vaultPath
        val existingTarget = selectedRestoreTargetDir
        val prevClient = activeRecoveryClient
        val prevTemp = stagedArchiveTempPath
        activeRecoveryClient = null
        stagedArchiveTempPath = null
        stagedRestore = null
        isBusy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    runCatching { prevClient?.close() }
                    prevTemp?.let { deleteTempFileQuietly(it) }

                    val prepared = prepareBackupArchiveForRead(archivePathOrUri)
                        ?: error("Cannot access backup archive")
                    val recovery = openVaultRecoveryClient()
                    try {
                        val stagingParent = defaultStagingParentDir(existingTarget ?: currentVault)
                        val staged = recovery.stageRestore(
                            archivePath = prepared.first,
                            passphrase = passphrase?.takeIf { it.isNotEmpty() },
                            stagingParentDir = stagingParent,
                            deviceName = deviceName,
                        )
                        Triple(staged, recovery, if (prepared.second) prepared.first else null)
                    } catch (t: Throwable) {
                        runCatching { recovery.close() }
                        if (prepared.second) deleteTempFileQuietly(prepared.first)
                        throw t
                    }
                }
            }.onSuccess { (staged, recovery, tempPath) ->
                activeRecoveryClient = recovery
                stagedArchiveTempPath = tempPath
                stagedRestore = staged
                isBusy = false
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Staging restore failed")
            }
        }
    }

    fun activateStagedRestore(
        finalDir: String,
        onActivated: () -> Unit = {},
    ) {
        val staged = stagedRestore ?: return
        val recovery = activeRecoveryClient ?: run {
            errorMessage = "Restore session expired; please stage the backup archive again."
            return
        }
        val tempPath = stagedArchiveTempPath
        isBusy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val activated = recovery.activateRestore(staged.restoreId, finalDir)
                    runCatching { recovery.close() }
                    tempPath?.let { deleteTempFileQuietly(it) }
                    activated
                }
            }.onSuccess { activated ->
                activeRecoveryClient = null
                stagedArchiveTempPath = null
                stagedRestore = null
                verifiedArchive = null
                isBusy = false
                onActivated()
                onSwitchToRestoredVault(activated.activatedDir)
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Activation failed")
            }
        }
    }

    fun runVaultCheck(scopeKind: VaultCheckScopeDto) {
        val client = clientProvider()
        isBusy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.checkVault(scopeKind) }
            }.onSuccess { report ->
                vaultCheckReport = report
                report.lastVerifiedBackupUtc?.let { lastVerifiedBackupUtc = it }
                isBusy = false
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Vault check failed")
            }
        }
    }

    fun rebuildDerivedIndexes() {
        val client = clientProvider()
        isBusy = true
        errorMessage = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.rebuildDerivedIndexes() }
            }.onSuccess { report ->
                vaultCheckReport = report
                isBusy = false
                onVaultMutated()
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Rebuild indexes failed")
            }
        }
    }

    fun generateDiagnostics() {
        val client = clientProvider()
        isBusy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.exportDiagnostics() }
            }.onSuccess { report ->
                diagnosticReport = report
                isBusy = false
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
            }
        }
    }

    fun checkWebDavRemoteCompatibility(okToast: String, legacyToast: String) {
        val client = clientProvider()
        isBusy = true
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { client.checkWebDavRemote() }
            }.onSuccess { report ->
                remoteCompatReport = report
                isBusy = false
                when (report.status) {
                    RemoteCompatibilityStatusDto.Compatible -> onNotify(okToast)
                    RemoteCompatibilityStatusDto.LegacyRemoteRequiresIsolation -> onNotify(legacyToast)
                    else -> onNotify(report.message.ifBlank { report.status.name })
                }
            }.onFailure { err ->
                isBusy = false
                errorMessage = err.message
                onNotify(err.message ?: "Remote check failed")
            }
        }
    }
}
