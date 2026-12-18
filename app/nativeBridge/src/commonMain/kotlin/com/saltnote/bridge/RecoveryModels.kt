package com.saltnote.bridge

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class WalIntegrityReportDto(
    @SerialName("wal_exists") val walExists: Boolean = false,
    @SerialName("wal_size_bytes") val walSizeBytes: Long = 0,
    @SerialName("complete_frames") val completeFrames: Long = 0,
    @SerialName("trailing_partial_bytes") val trailingPartialBytes: Long = 0,
    @SerialName("mid_file_corrupt_offset") val midFileCorruptOffset: Long? = null,
    @SerialName("corrupt_delta_files") val corruptDeltaFiles: List<String> = emptyList(),
    @SerialName("forensic_copy_path") val forensicCopyPath: String? = null,
    @SerialName("can_auto_migrate") val canAutoMigrate: Boolean = true,
    @SerialName("blocks_sync") val blocksSync: Boolean = false,
)

@Serializable
data class VaultInspectionReportDto(
    @SerialName("vault_path_hint") val vaultPathHint: String = "",
    @SerialName("detected_vault_version") val detectedVaultVersion: Int? = null,
    @SerialName("detected_workflow_db_version") val detectedWorkflowDbVersion: Int? = null,
    @SerialName("detected_history_db_version") val detectedHistoryDbVersion: Int? = null,
    @SerialName("detected_index_db_version") val detectedIndexDbVersion: Int? = null,
    @SerialName("page_count") val pageCount: Int = 0,
    @SerialName("delta_file_count") val deltaFileCount: Int = 0,
    @SerialName("asset_count") val assetCount: Int = 0,
    @SerialName("workflow_draft_count") val workflowDraftCount: Int = 0,
    @SerialName("recall_draft_count") val recallDraftCount: Int = 0,
    @SerialName("estimated_vault_bytes") val estimatedVaultBytes: Long = 0,
    @SerialName("available_disk_bytes") val availableDiskBytes: Long? = null,
    @SerialName("wal_integrity") val walIntegrity: WalIntegrityReportDto = WalIntegrityReportDto(),
    val warnings: List<String> = emptyList(),
    @SerialName("blocking_errors") val blockingErrors: List<String> = emptyList(),
)

@Serializable
data class UpgradeCheckpointInfoDto(
    @SerialName("checkpoint_id") val checkpointId: String,
    @SerialName("checkpoint_dir") val checkpointDir: String,
    @SerialName("source_version") val sourceVersion: Int,
    @SerialName("created_at_utc") val createdAtUtc: Long,
    @SerialName("page_count") val pageCount: Int,
    @SerialName("asset_count") val assetCount: Int,
    @SerialName("total_bytes") val totalBytes: Long,
    @SerialName("manifest_sha256") val manifestSha256: String,
    @SerialName("verified_readonly") val verifiedReadonly: Boolean = false,
)

@Serializable
enum class BackupVerificationStatusDto {
    @SerialName("verified") Verified,
    @SerialName("pending_verification") PendingVerification,
    @SerialName("incomplete") Incomplete,
}

@Serializable
enum class BackupMissingReasonDto {
    @SerialName("asset_missing") AssetMissing,
    @SerialName("asset_hash_mismatch") AssetHashMismatch,
    @SerialName("local_link_unbundled") LocalLinkUnbundled,
    @SerialName("local_link_missing") LocalLinkMissing,
    @SerialName("draft_snapshot_corrupt") DraftSnapshotCorrupt,
}

@Serializable
data class BackupMissingItemDto(
    val kind: String,
    @SerialName("object_id") val objectId: String,
    val label: String,
    val reason: BackupMissingReasonDto,
    val detail: String = "",
)

@Serializable
data class BackupOptionsDto(
    val encrypt: Boolean = true,
    val compress: Boolean = true,
    @SerialName("include_local_link_material_ids") val includeLocalLinkMaterialIds: List<String> = emptyList(),
    @SerialName("allow_incomplete_rescue") val allowIncompleteRescue: Boolean = false,
)

@Serializable
data class BackupManifestDto(
    @SerialName("format_version") val formatVersion: Int = 1,
    @SerialName("vault_format_version") val vaultFormatVersion: Int = 2,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0,
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("is_complete") val isComplete: Boolean = true,
    @SerialName("contains_private") val containsPrivate: Boolean = false,
    @SerialName("page_count") val pageCount: Int = 0,
    @SerialName("active_page_count") val activePageCount: Int = 0,
    @SerialName("deleted_page_count") val deletedPageCount: Int = 0,
    @SerialName("asset_count") val assetCount: Int = 0,
    @SerialName("history_entry_count") val historyEntryCount: Int = 0,
    @SerialName("draft_count") val draftCount: Int = 0,
    @SerialName("exam_count") val examCount: Int = 0,
    @SerialName("root_state_hash") val rootStateHash: String = "",
    @SerialName("missing_items") val missingItems: List<BackupMissingItemDto> = emptyList(),
)

@Serializable
data class BackupResultDto(
    @SerialName("archive_path") val archivePath: String,
    @SerialName("archive_size_bytes") val archiveSizeBytes: Long,
    @SerialName("archive_sha256") val archiveSha256: String,
    val status: BackupVerificationStatusDto,
    val manifest: BackupManifestDto,
    @SerialName("verified_at_utc") val verifiedAtUtc: Long? = null,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class BackupVerifyResultDto(
    @SerialName("archive_sha256") val archiveSha256: String,
    @SerialName("archive_size_bytes") val archiveSizeBytes: Long,
    val encrypted: Boolean = true,
    val manifest: BackupManifestDto,
    @SerialName("estimated_restore_bytes") val estimatedRestoreBytes: Long = 0,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class RestoreStageResultDto(
    @SerialName("restore_id") val restoreId: String,
    @SerialName("staged_dir") val stagedDir: String,
    @SerialName("archive_sha256") val archiveSha256: String,
    @SerialName("new_device_id") val newDeviceId: String,
    @SerialName("root_hash_matched") val rootHashMatched: Boolean = false,
    @SerialName("verified_page_count") val verifiedPageCount: Int = 0,
    @SerialName("verified_asset_count") val verifiedAssetCount: Int = 0,
    @SerialName("cold_reopen_verified") val coldReopenVerified: Boolean = false,
    @SerialName("unbundled_local_links") val unbundledLocalLinks: List<BackupMissingItemDto> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
data class RestoreActivationResultDto(
    @SerialName("restore_id") val restoreId: String,
    @SerialName("activated_dir") val activatedDir: String,
    @SerialName("new_device_id") val newDeviceId: String,
    @SerialName("sync_disabled_by_default") val syncDisabledByDefault: Boolean = true,
    val warnings: List<String> = emptyList(),
)

@Serializable
enum class VaultCheckScopeDto {
    @SerialName("quick") Quick,
    @SerialName("full") Full,
}

@Serializable
enum class VaultCheckSeverityDto {
    @SerialName("info") Info,
    @SerialName("warning") Warning,
    @SerialName("error") Error,
}

@Serializable
data class VaultCheckIssueDto(
    val code: String,
    val severity: VaultCheckSeverityDto,
    val category: String,
    val message: String,
    val repairable: Boolean = false,
    @SerialName("repair_hint") val repairHint: String? = null,
)

@Serializable
data class VaultCheckReportDto(
    @SerialName("checked_at_utc") val checkedAtUtc: Long = 0,
    @SerialName("vault_format_version") val vaultFormatVersion: Int = 2,
    @SerialName("pending_edits_hint") val pendingEditsHint: Boolean = false,
    @SerialName("last_verified_backup_utc") val lastVerifiedBackupUtc: Long? = null,
    @SerialName("missing_assets") val missingAssets: List<BackupMissingItemDto> = emptyList(),
    @SerialName("pending_sync_deltas") val pendingSyncDeltas: Long = 0,
    @SerialName("index_refresh_needed") val indexRefreshNeeded: Boolean = false,
    @SerialName("unrecovered_drafts") val unrecoveredDrafts: Int = 0,
    @SerialName("wal_integrity") val walIntegrity: WalIntegrityReportDto = WalIntegrityReportDto(),
    val issues: List<VaultCheckIssueDto> = emptyList(),
)

@Serializable
data class DiagnosticReportDto(
    @SerialName("correlation_id") val correlationId: String,
    @SerialName("generated_at_utc") val generatedAtUtc: Long,
    @SerialName("app_version") val appVersion: String,
    @SerialName("vault_format_version") val vaultFormatVersion: Int,
    @SerialName("workflow_db_version") val workflowDbVersion: Int? = null,
    @SerialName("history_db_version") val historyDbVersion: Int? = null,
    @SerialName("index_db_version") val indexDbVersion: Int? = null,
    @SerialName("page_count") val pageCount: Int = 0,
    @SerialName("active_page_count") val activePageCount: Int = 0,
    @SerialName("deleted_page_count") val deletedPageCount: Int = 0,
    @SerialName("card_count") val cardCount: Int = 0,
    @SerialName("asset_count") val assetCount: Int = 0,
    @SerialName("error_codes") val errorCodes: List<String> = emptyList(),
    @SerialName("check_duration_ms") val checkDurationMs: Long = 0,
)

@Serializable
enum class TrashTargetKindDto {
    @SerialName("page") Page,
    @SerialName("document") Document,
    @SerialName("canvas") Canvas,
    @SerialName("material") Material,
    @SerialName("flashcard") Flashcard,
    @SerialName("exam_record") ExamRecord,
    @SerialName("recall_record") RecallRecord,
}

@Serializable
enum class TrashDeletionReasonDto {
    @SerialName("user_deleted") UserDeleted,
    @SerialName("archived") Archived,
    @SerialName("leech_split") LeechSplit,
}

@Serializable
data class TrashItemSummaryDto(
    @SerialName("target_kind") val targetKind: TrashTargetKindDto,
    @SerialName("page_id") val pageId: String,
    @SerialName("object_id") val objectId: String,
    val title: String,
    @SerialName("deleted_at_utc") val deletedAtUtc: Long = 0,
    @SerialName("deleted_by_device_id") val deletedByDeviceId: String = "",
    @SerialName("active_deletion_ids") val activeDeletionIds: List<String> = emptyList(),
    @SerialName("asset_count") val assetCount: Int = 0,
    @SerialName("estimated_bytes") val estimatedBytes: Long = 0,
    @SerialName("linked_count") val linkedCount: Int = 0,
    @SerialName("parent_page_deleted") val parentPageDeleted: Boolean = false,
    val reason: TrashDeletionReasonDto = TrashDeletionReasonDto.UserDeleted,
    @SerialName("is_private") val isPrivate: Boolean = false,
)

@Serializable
data class RestoreDeletedResultDto(
    @SerialName("target_kind") val targetKind: TrashTargetKindDto,
    @SerialName("page_id") val pageId: String,
    @SerialName("object_id") val objectId: String,
    @SerialName("restored_parent_page") val restoredParentPage: Boolean = false,
    @SerialName("renamed_title") val renamedTitle: String? = null,
    @SerialName("needs_local_rebind") val needsLocalRebind: Boolean = false,
    @SerialName("remaining_deletion_ids") val remainingDeletionIds: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

@Serializable
enum class VersionObjectKindDto {
    @SerialName("page") Page,
    @SerialName("document") Document,
    @SerialName("canvas") Canvas,
    @SerialName("pdf_annotation") PdfAnnotation,
}

@Serializable
enum class VersionSnapshotReasonDto {
    @SerialName("auto_periodic") AutoPeriodic,
    @SerialName("pre_delete") PreDelete,
    @SerialName("pre_restore") PreRestore,
    @SerialName("pre_batch_ai") PreBatchAi,
    @SerialName("pre_sync_conflict") PreSyncConflict,
    @SerialName("manual_pin") ManualPin,
}

@Serializable
data class VersionHistoryEntryDto(
    @SerialName("version_id") val versionId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("object_kind") val objectKind: VersionObjectKindDto,
    @SerialName("object_id") val objectId: String,
    val label: String? = null,
    @SerialName("content_hash") val contentHash: String = "",
    @SerialName("base_vector_hex") val baseVectorHex: String = "",
    val reason: VersionSnapshotReasonDto = VersionSnapshotReasonDto.AutoPeriodic,
    @SerialName("created_at_utc") val createdAtUtc: Long = 0,
    @SerialName("device_id") val deviceId: String = "",
    val pinned: Boolean = false,
    @SerialName("captured_private") val capturedPrivate: Boolean = false,
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("missing_assets") val missingAssets: List<String> = emptyList(),
)

@Serializable
data class VersionDiffLineDto(
    val kind: String,
    val text: String,
)

@Serializable
data class VersionDiffPreviewDto(
    @SerialName("version_id") val versionId: String,
    @SerialName("page_id") val pageId: String,
    @SerialName("object_kind") val objectKind: VersionObjectKindDto,
    @SerialName("object_id") val objectId: String,
    @SerialName("current_content_hash") val currentContentHash: String,
    @SerialName("snapshot_content_hash") val snapshotContentHash: String,
    val lines: List<VersionDiffLineDto> = emptyList(),
    @SerialName("before_summary") val beforeSummary: String = "",
    @SerialName("after_summary") val afterSummary: String = "",
    @SerialName("is_private") val isPrivate: Boolean = false,
    @SerialName("missing_assets") val missingAssets: List<String> = emptyList(),
    @SerialName("concurrent_change_detected") val concurrentChangeDetected: Boolean = false,
)

@Serializable
enum class VersionRestoreModeDto {
    @SerialName("restore_as_copy") RestoreAsCopy,
    @SerialName("restore_in_place") RestoreInPlace,
}

@Serializable
data class VersionRestoreResultDto(
    @SerialName("version_id") val versionId: String,
    val mode: VersionRestoreModeDto,
    @SerialName("new_page_id") val newPageId: String? = null,
    @SerialName("new_object_id") val newObjectId: String? = null,
    @SerialName("affected_summary") val affectedSummary: List<String> = emptyList(),
    @SerialName("object_id_map") val objectIdMap: Map<String, String> = emptyMap(),
)

@Serializable
enum class RemoteCompatibilityStatusDto {
    @SerialName("compatible") Compatible,
    @SerialName("legacy_remote_requires_isolation") LegacyRemoteRequiresIsolation,
    @SerialName("unsupported_future_remote") UnsupportedFutureRemote,
    @SerialName("remote_mismatch_needs_confirm") RemoteMismatchNeedsConfirm,
}

@Serializable
data class WebDavRemoteCheckResultDto(
    val status: RemoteCompatibilityStatusDto,
    @SerialName("remote_vault_id") val remoteVaultId: String? = null,
    @SerialName("remote_format_version") val remoteFormatVersion: Int? = null,
    @SerialName("has_existing_data") val hasExistingData: Boolean = false,
    @SerialName("config_exists") val configExists: Boolean = false,
    val message: String = "",
)
