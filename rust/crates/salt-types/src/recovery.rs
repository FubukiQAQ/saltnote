use crate::{
    ExtractionBudget, ExtractionWarning, HaloPreset, LocalUiPrefs, PdfInkStrokeDto, PdfPageText,
    ProviderConfig, ReaderPrefs, RecallAttempt, RunStatus, StudyDraftBundle, StudyDraftParams,
    WorkflowCommitReceipt, WorkflowDefinition,
};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub const VAULT_FORMAT_VERSION: u32 = 2;
pub const BACKUP_FORMAT_VERSION: u32 = 1;
pub const WORKFLOW_DB_SCHEMA_VERSION: u32 = 2;
pub const HISTORY_DB_SCHEMA_VERSION: u32 = 1;
pub const INDEX_DB_SCHEMA_VERSION: u32 = 2;

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VaultFormatState {
    #[default]
    Empty,
    LegacyV08,
    Current,
    UnknownFuture {
        version: u32,
    },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct WalIntegrityReport {
    pub wal_exists: bool,
    pub wal_size_bytes: u64,
    pub complete_frames: u64,
    pub trailing_partial_bytes: u64,
    pub mid_file_corrupt_offset: Option<u64>,
    pub corrupt_delta_files: Vec<String>,
    pub forensic_copy_path: Option<String>,
    pub can_auto_migrate: bool,
    pub blocks_sync: bool,
}

impl Default for WalIntegrityReport {
    fn default() -> Self {
        Self {
            wal_exists: false,
            wal_size_bytes: 0,
            complete_frames: 0,
            trailing_partial_bytes: 0,
            mid_file_corrupt_offset: None,
            corrupt_delta_files: Vec::new(),
            forensic_copy_path: None,
            can_auto_migrate: true,
            blocks_sync: false,
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct VaultInspectionReport {
    pub vault_path_hint: String,
    pub format_state: VaultFormatState,
    pub detected_vault_version: Option<u32>,
    pub detected_workflow_db_version: Option<u32>,
    pub detected_history_db_version: Option<u32>,
    pub detected_index_db_version: Option<u32>,
    pub page_count: u32,
    pub delta_file_count: u32,
    pub asset_count: u32,
    pub workflow_draft_count: u32,
    pub recall_draft_count: u32,
    pub estimated_vault_bytes: u64,
    pub available_disk_bytes: Option<u64>,
    pub wal_integrity: WalIntegrityReport,
    pub warnings: Vec<String>,
    pub blocking_errors: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum UpgradeStage {
    Prepared,
    LocalMigrated,
    Verified,
    Activated,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpgradeLogRecord {
    pub migration_id: String,
    pub from_version: u32,
    pub to_version: u32,
    pub stage: UpgradeStage,
    #[serde(default)]
    pub checkpoint_id: Option<String>,
    #[serde(default)]
    pub backup_id: Option<String>,
    #[serde(default)]
    pub last_step_result: String,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpgradeCheckpointInfo {
    pub checkpoint_id: String,
    pub checkpoint_dir: String,
    pub source_version: u32,
    pub created_at_utc: i64,
    pub page_count: u32,
    pub asset_count: u32,
    pub total_bytes: u64,
    pub manifest_sha256: String,
    #[serde(default)]
    pub verified_readonly: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AssetRetentionScope {
    ActiveOnly,
    FullRetention,
}

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum BackupScope {
    #[default]
    Full,
    Custom {
        #[serde(default = "yes")]
        include_drafts: bool,
        #[serde(default = "yes")]
        include_history: bool,
        #[serde(default)]
        include_local_links: bool,
    },
}

fn yes() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct BackupOptions {
    pub scope: BackupScope,
    pub encrypt: bool,
    pub compress: bool,
    pub include_local_link_material_ids: Vec<String>,
    pub allow_incomplete_rescue: bool,
}
impl Default for BackupOptions {
    fn default() -> Self {
        Self {
            scope: BackupScope::Full,
            encrypt: true,
            compress: true,
            include_local_link_material_ids: Vec::new(),
            allow_incomplete_rescue: false,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum BackupVerificationStatus {
    Verified,
    PendingVerification,
    Incomplete,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum BackupMissingReason {
    AssetMissing,
    AssetHashMismatch,
    LocalLinkUnbundled,
    LocalLinkMissing,
    DraftSnapshotCorrupt,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackupMissingItem {
    pub kind: String,
    pub object_id: String,
    pub label: String,
    pub reason: BackupMissingReason,
    #[serde(default)]
    pub detail: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BackupEntryMeta {
    pub path: String,
    pub size_bytes: u64,
    pub sha256: String,
    pub required: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackupManifest {
    pub format_version: u32,
    pub vault_format_version: u32,
    pub created_at_utc: i64,
    pub app_version: String,
    pub scope: BackupScope,
    pub is_complete: bool,
    pub contains_private: bool,
    pub page_count: u32,
    pub active_page_count: u32,
    pub deleted_page_count: u32,
    pub asset_count: u32,
    #[serde(default)]
    pub history_entry_count: u32,
    #[serde(default)]
    pub draft_count: u32,
    #[serde(default)]
    pub exam_count: u32,
    pub root_state_hash: String,
    pub page_state_hashes: BTreeMap<String, String>,
    pub required_components: Vec<String>,
    pub entries: Vec<BackupEntryMeta>,
    #[serde(default)]
    pub missing_items: Vec<BackupMissingItem>,
}
impl Default for BackupManifest {
    fn default() -> Self {
        Self {
            format_version: BACKUP_FORMAT_VERSION,
            vault_format_version: VAULT_FORMAT_VERSION,
            created_at_utc: crate::now_utc_ms(),
            app_version: env!("CARGO_PKG_VERSION").into(),
            scope: BackupScope::Full,
            is_complete: true,
            contains_private: false,
            page_count: 0,
            active_page_count: 0,
            deleted_page_count: 0,
            asset_count: 0,
            history_entry_count: 0,
            draft_count: 0,
            exam_count: 0,
            root_state_hash: String::new(),
            page_state_hashes: BTreeMap::new(),
            required_components: Vec::new(),
            entries: Vec::new(),
            missing_items: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackupResult {
    pub archive_path: String,
    pub archive_size_bytes: u64,
    pub archive_sha256: String,
    pub status: BackupVerificationStatus,
    pub manifest: BackupManifest,
    #[serde(default)]
    pub verified_at_utc: Option<i64>,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BackupVerifyResult {
    pub archive_sha256: String,
    pub archive_size_bytes: u64,
    pub encrypted: bool,
    pub manifest: BackupManifest,
    pub estimated_restore_bytes: u64,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RestoreStageResult {
    pub restore_id: String,
    pub staged_dir: String,
    pub archive_sha256: String,
    pub new_device_id: String,
    pub root_hash_matched: bool,
    pub verified_page_count: u32,
    pub verified_asset_count: u32,
    pub cold_reopen_verified: bool,
    #[serde(default)]
    pub unbundled_local_links: Vec<BackupMissingItem>,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RestoreActivationResult {
    pub restore_id: String,
    pub activated_dir: String,
    pub new_device_id: String,
    pub sync_disabled_by_default: bool,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VaultCheckScope {
    Quick,
    Full,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VaultCheckSeverity {
    Info,
    Warning,
    Error,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VaultCheckIssue {
    pub code: String,
    pub severity: VaultCheckSeverity,
    pub category: String,
    pub message: String,
    pub repairable: bool,
    #[serde(default)]
    pub repair_hint: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct VaultCheckReport {
    pub checked_at_utc: i64,
    pub vault_format_version: u32,
    pub pending_edits_hint: bool,
    #[serde(default)]
    pub last_verified_backup_utc: Option<i64>,
    pub missing_assets: Vec<BackupMissingItem>,
    pub pending_sync_deltas: u64,
    pub index_refresh_needed: bool,
    pub unrecovered_drafts: u32,
    pub wal_integrity: WalIntegrityReport,
    pub issues: Vec<VaultCheckIssue>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DiagnosticReport {
    pub correlation_id: String,
    pub generated_at_utc: i64,
    pub app_version: String,
    pub vault_format_version: u32,
    pub workflow_db_version: Option<u32>,
    pub history_db_version: Option<u32>,
    pub index_db_version: Option<u32>,
    pub page_count: u32,
    pub active_page_count: u32,
    pub deleted_page_count: u32,
    pub card_count: u32,
    pub asset_count: u32,
    pub error_codes: Vec<String>,
    pub check_duration_ms: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableRouterModel {
    #[serde(flatten)]
    pub provider: ProviderConfig,
    #[serde(default = "yes")]
    pub needs_review: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct PortableDefaultRoutes {
    pub default_text_provider: String,
    pub default_vision_provider: String,
    pub default_audio_provider: String,
    pub default_embedding_provider: String,
    pub embedding_model: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableConfigDto {
    #[serde(default)]
    pub router_models: Vec<PortableRouterModel>,
    #[serde(default)]
    pub default_routes: PortableDefaultRoutes,
    #[serde(default)]
    pub halo_presets: Vec<HaloPreset>,
    #[serde(default)]
    pub ui_prefs: LocalUiPrefs,
    #[serde(default = "yes")]
    pub webdav_needs_review: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableReaderPrefs {
    pub material_id: String,
    pub source_hash: String,
    pub prefs: ReaderPrefs,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableWorkflowRun {
    pub run_id: String,
    pub run: PortableWorkflowRunData,
    #[serde(default)]
    pub snapshot_sha256: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableWorkflowRunData {
    pub run_id: String,
    pub material_id: String,
    pub page_id: String,
    pub source_hash: String,
    pub source_is_private: bool,
    pub template_id: String,
    pub template_revision: u32,
    pub definition_snapshot: WorkflowDefinition,
    pub input_fingerprint: String,
    pub status: RunStatus,
    pub current_step: String,
    pub step_states: BTreeMap<String, String>,
    pub draft_revision: u32,
    #[serde(default)]
    pub draft_bundle: Option<StudyDraftBundle>,
    pub extracted_pages: Vec<PdfPageText>,
    #[serde(default)]
    pub warning_pages: Option<ExtractionWarning>,
    #[serde(default)]
    pub commit_receipt: Option<WorkflowCommitReceipt>,
    #[serde(default)]
    pub error_code: Option<String>,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    pub input: PortableWorkflowInput,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableWorkflowInput {
    #[serde(default)]
    pub page_range: Option<String>,
    pub provider_id: String,
    pub draft_params: StudyDraftParams,
    pub extraction_budget: ExtractionBudget,
    #[serde(default)]
    pub confirmed_page_indices: Option<Vec<u32>>,
    pub selected_page_indices: Vec<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PortableRecallStroke {
    pub attempt_id: String,
    pub stroke_id: String,
    pub seq: i64,
    pub stroke: PdfInkStrokeDto,
    pub erased: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct PortableWorkflowBundle {
    pub templates: Vec<WorkflowDefinition>,
    pub reader_prefs: Vec<PortableReaderPrefs>,
    pub workflow_runs: Vec<PortableWorkflowRun>,
    pub recall_attempts: Vec<RecallAttempt>,
    pub recall_strokes: Vec<PortableRecallStroke>,
    pub exams: Vec<serde_json::Value>,
    pub history: Vec<serde_json::Value>,
}

// ============================================================================
// Trash & Version History Models (Section 8) + Remote Compatibility (Section 9)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TrashTargetKind {
    Page,
    Document,
    Canvas,
    Material,
    Flashcard,
    ExamRecord,
    RecallRecord,
}

impl TrashTargetKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Page => "page",
            Self::Document => "document",
            Self::Canvas => "canvas",
            Self::Material => "material",
            Self::Flashcard => "flashcard",
            Self::ExamRecord => "exam_record",
            Self::RecallRecord => "recall_record",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TrashDeletionReason {
    #[default]
    UserDeleted,
    Archived,
    LeechSplit,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TrashEventKind {
    Deleted,
    Restored,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TrashEvent {
    pub event_id: String,
    pub deletion_id: String,
    pub target_kind: TrashTargetKind,
    pub page_id: String,
    pub object_id: String,
    pub kind: TrashEventKind,
    #[serde(default)]
    pub reason: TrashDeletionReason,
    #[serde(default)]
    pub observed_deletion_ids: Vec<String>,
    #[serde(default)]
    pub device_id: String,
    pub at_utc: i64,
    #[serde(default)]
    pub title_hint: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TrashItemSummary {
    pub target_kind: TrashTargetKind,
    pub page_id: String,
    pub object_id: String,
    pub title: String,
    pub deleted_at_utc: i64,
    pub deleted_by_device_id: String,
    pub active_deletion_ids: Vec<String>,
    pub asset_count: u32,
    pub estimated_bytes: u64,
    pub linked_count: u32,
    pub parent_page_deleted: bool,
    pub reason: TrashDeletionReason,
    #[serde(default)]
    pub is_private: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RestoreDeletedResult {
    pub target_kind: TrashTargetKind,
    pub page_id: String,
    pub object_id: String,
    pub restored_parent_page: bool,
    #[serde(default)]
    pub renamed_title: Option<String>,
    pub needs_local_rebind: bool,
    #[serde(default)]
    pub remaining_deletion_ids: Vec<String>,
    #[serde(default)]
    pub warnings: Vec<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VersionObjectKind {
    Page,
    Document,
    Canvas,
    PdfAnnotation,
}

impl VersionObjectKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Page => "page",
            Self::Document => "document",
            Self::Canvas => "canvas",
            Self::PdfAnnotation => "pdf_annotation",
        }
    }

    pub fn from_str_safe(s: &str) -> Self {
        match s {
            "document" => Self::Document,
            "canvas" => Self::Canvas,
            "pdf_annotation" => Self::PdfAnnotation,
            _ => Self::Page,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VersionSnapshotReason {
    AutoPeriodic,
    PreDelete,
    PreRestore,
    PreBatchAi,
    PreSyncConflict,
    ManualPin,
}

impl VersionSnapshotReason {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::AutoPeriodic => "auto_periodic",
            Self::PreDelete => "pre_delete",
            Self::PreRestore => "pre_restore",
            Self::PreBatchAi => "pre_batch_ai",
            Self::PreSyncConflict => "pre_sync_conflict",
            Self::ManualPin => "manual_pin",
        }
    }

    pub fn from_str_safe(s: &str) -> Self {
        match s {
            "pre_delete" => Self::PreDelete,
            "pre_restore" => Self::PreRestore,
            "pre_batch_ai" => Self::PreBatchAi,
            "pre_sync_conflict" => Self::PreSyncConflict,
            "manual_pin" => Self::ManualPin,
            _ => Self::AutoPeriodic,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct VersionHistoryEntry {
    pub version_id: String,
    pub page_id: String,
    pub object_kind: VersionObjectKind,
    pub object_id: String,
    #[serde(default)]
    pub label: Option<String>,
    pub content_hash: String,
    pub base_vector_hex: String,
    pub reason: VersionSnapshotReason,
    pub created_at_utc: i64,
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub captured_private: bool,
    pub size_bytes: u64,
    #[serde(default)]
    pub payload_sha256: String,
    #[serde(default)]
    pub missing_assets: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct VersionDiffLine {
    /// `"unchanged"`, `"removed"`, or `"added"`.
    pub kind: String,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct VersionDiffPreview {
    pub version_id: String,
    pub page_id: String,
    pub object_kind: VersionObjectKind,
    pub object_id: String,
    pub current_content_hash: String,
    pub snapshot_content_hash: String,
    pub lines: Vec<VersionDiffLine>,
    pub before_summary: String,
    pub after_summary: String,
    pub is_private: bool,
    #[serde(default)]
    pub missing_assets: Vec<String>,
    pub concurrent_change_detected: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VersionRestoreMode {
    #[default]
    RestoreAsCopy,
    RestoreInPlace,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct VersionRestoreResult {
    pub version_id: String,
    pub mode: VersionRestoreMode,
    #[serde(default)]
    pub new_page_id: Option<String>,
    #[serde(default)]
    pub new_object_id: Option<String>,
    #[serde(default)]
    pub affected_summary: Vec<String>,
    #[serde(default)]
    pub object_id_map: BTreeMap<String, String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct PortableHistoryBundle {
    pub entries: Vec<VersionHistoryEntry>,
    pub entry_assets: BTreeMap<String, Vec<(String, String)>>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RemoteCompatibilityStatus {
    Compatible,
    LegacyRemoteRequiresIsolation,
    UnsupportedFutureRemote,
    RemoteMismatchNeedsConfirm,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WebDavRemoteCheckResult {
    pub status: RemoteCompatibilityStatus,
    #[serde(default)]
    pub remote_vault_id: Option<String>,
    #[serde(default)]
    pub remote_format_version: Option<u32>,
    pub has_existing_data: bool,
    pub config_exists: bool,
    pub message: String,
}
