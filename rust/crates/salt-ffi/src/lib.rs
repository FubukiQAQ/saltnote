mod exam;
mod maintenance;
pub use maintenance::VaultRecoveryService;
mod plan;
mod reader;
mod recall;
mod workflow;
#[cfg(test)]
mod bench_v08_tests;
#[cfg(test)]
mod bench_v10_rc_tests;

pub use reader::StudyProgressListener;
pub use workflow::WorkflowProgressListener;

use once_cell::sync::Lazy;
use parking_lot::{Mutex, RwLock};
use salt_canvas::{
    build_render_stroke, extract_markdown_context, ingest_raw_stroke_bytes,
    prepare_image_asset_webp, render_canvas_slice_webp, tessellate_stroke, CanvasSpatialIndex,
};
use salt_crdt::{VaultStore, MAIN_DOC_ID};
use salt_intel::{compute_retrievability, is_leech_card, IntelEngine};
use salt_router::{
    parse_flashcard_drafts, ChatMessagePayload, HaloInferenceRequest, InboxEnrichmentRequest,
    LearningChatRequest, ModelDiscoveryRequest, SaltRouter, SecretResolver, StreamSink,
};
use salt_sync::{
    BackoffSchedule, LanP2pNode, RelayEnrichRequest, RemoteSyncScope, SaltRelayHandler,
    WebDavSyncClient,
};
use salt_types::{
    content_addressed_asset_rel_path, decode_raw_points_le, extract_verified_citations,
    is_local_or_rfc1918_endpoint, new_ulid, now_utc_ms, redact_sensitive_text, AiProviderKind,
    BrushKind, CanvasImageNode, CanvasSnapshot, EmbeddingSyncReport, FlashCard, FlashcardDraft,
    GroundingChunk, HaloAnnotation, HaloCitation, HaloOutputMode, HaloTurn, HaloTurnRole,
    InboxItem, LocalSyncPrefs, LocalUiPrefs, PageMode, PageSnapshot, ProviderConfig, RectF,
    ReviewLog, ReviewRating, RouterConfig, SaltError, SaltResult, StrokeTransform,
    SyncNetworkPolicy, TranscriptStatus, VisionPolicy, WebDavConfig,
};
use serde::Serialize;
use serde_json::json;
use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;
use thiserror::Error;
use tokio::runtime::{Builder as RtBuilder, Runtime};
use tokio_util::sync::CancellationToken;

uniffi::setup_scaffolding!();

static GLOBAL_RUNTIME: Lazy<Runtime> = Lazy::new(|| {
    let _ = rustls::crypto::ring::default_provider().install_default();
    RtBuilder::new_multi_thread()
        .worker_threads(4)
        .thread_name("saltnote-rt")
        .enable_all()
        .build()
        .expect("Failed to initialize SaltNote Tokio runtime")
});

#[derive(Debug, Error, uniffi::Error)]
pub enum FfiError {
    #[error("PrivacyBlocked: {detail}")]
    PrivacyBlocked { detail: String },
    #[error("NotFound: {detail}")]
    NotFound { detail: String },
    #[error("InvalidInput: {detail}")]
    InvalidInput { detail: String },
    #[error("Conflict: {detail}")]
    Conflict { detail: String },
    #[error("PDF extraction ({code}): {detail}")]
    PdfExtraction { code: String, detail: String },
    #[error("Invalid study draft: {detail}")]
    InvalidStudyDraft { detail: String },
    #[error("Cancelled")]
    Cancelled,
    #[error("Internal: {detail}")]
    Internal { detail: String },
}

impl From<SaltError> for FfiError {
    fn from(value: SaltError) -> Self {
        match value {
            SaltError::PrivacyBlocked { endpoint, reason } => FfiError::PrivacyBlocked {
                detail: format!("{endpoint}: {reason}"),
            },
            SaltError::PageNotFound(m) | SaltError::SecretNotFound(m) => {
                FfiError::NotFound { detail: m }
            }
            SaltError::InvalidInput(m) => FfiError::InvalidInput { detail: m },
            SaltError::Cancelled => FfiError::Cancelled,
            SaltError::WorkflowConflict(detail) => FfiError::Conflict { detail },
            SaltError::PdfExtraction { code, message } => FfiError::PdfExtraction {
                code: code.as_str().into(),
                detail: message,
            },
            SaltError::InvalidStudyDraft(detail) => FfiError::InvalidStudyDraft { detail },
            other => FfiError::Internal {
                detail: format!("{}: {}", other.stable_error_code(), redact_sensitive_text(&other.to_string())),
            },
        }
    }
}

/// Platform-backed OS secure secret storage implemented in Kotlin (Android Keystore / Windows DPAPI / Keychain / SecretService).
#[uniffi::export(callback_interface)]
pub trait PlatformSecretStore: Send + Sync {
    fn get_secret(&self, key_ref: String) -> Result<String, FfiError>;
}

/// Streaming callback interface for Salt Halo crystal bubbles.
#[uniffi::export(callback_interface)]
pub trait HaloStreamCallback: Send + Sync {
    fn on_delta(&self, chunk: String);
    fn on_complete(&self, full_markdown: String, halo_json: String);
    fn on_error(&self, code: String, message: String);
}

struct FfiSecretBridge {
    inner: Box<dyn PlatformSecretStore>,
}

impl SecretResolver for FfiSecretBridge {
    fn resolve_secret(&self, key_ref: &str) -> SaltResult<String> {
        self.inner
            .get_secret(key_ref.to_string())
            .map_err(|e| SaltError::SecretNotFound(e.to_string()))
    }
}

struct FfiStreamBridge {
    callback: Box<dyn HaloStreamCallback>,
    vault: Arc<VaultStore>,
    page_id: String,
    halo_id: String,
    user_turn_content: Option<String>,
    allowed_citations: Vec<HaloCitation>,
    hint_level: u8,
    append_mode: bool,
}

impl FfiStreamBridge {
    fn persist_completion(&self, full_text: &str) -> SaltResult<HaloAnnotation> {
        let verified = extract_verified_citations(full_text, &self.allowed_citations);
        let user_turn = self
            .user_turn_content
            .as_ref()
            .map(|content| halo_turn(HaloTurnRole::User, content.clone()));
        let assistant_turn = HaloTurn {
            hint_level: self.hint_level,
            citations: verified.clone(),
            ..halo_turn(HaloTurnRole::Assistant, full_text.to_owned())
        };
        if self.append_mode {
            return self.vault.append_halo_turns(
                &self.page_id,
                &self.halo_id,
                user_turn,
                assistant_turn,
            );
        }

        let mut halo = self
            .vault
            .get_page_snapshot(&self.page_id)?
            .halos
            .into_iter()
            .find(|halo| halo.halo_id == self.halo_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Halo {} not found", self.halo_id)))?;
        halo.response_markdown = full_text.to_owned();
        halo.citations = verified;
        if let Some(user_turn) = user_turn {
            halo.thread = vec![user_turn, assistant_turn];
        }
        self.vault.upsert_halo(&halo)?;
        Ok(halo)
    }
}

impl StreamSink for FfiStreamBridge {
    fn on_delta(&self, text_chunk: &str) {
        self.callback.on_delta(text_chunk.to_string());
    }

    fn on_complete(&self, full_text: &str) {
        match self.persist_completion(full_text).and_then(|halo| {
            serde_json::to_string(&halo).map_err(|err| SaltError::Io(err.to_string()))
        }) {
            Ok(halo_json) => self.callback.on_complete(full_text.to_owned(), halo_json),
            Err(err) => self.on_error(&err),
        }
    }

    fn on_error(&self, err: &SaltError) {
        forward_stream_error(self.callback.as_ref(), err);
    }
}

struct FfiBriefingStreamBridge {
    callback: Box<dyn HaloStreamCallback>,
    page_id: String,
    allowed_citations: Vec<HaloCitation>,
}

impl StreamSink for FfiBriefingStreamBridge {
    fn on_delta(&self, text_chunk: &str) {
        self.callback.on_delta(text_chunk.to_owned());
    }

    fn on_complete(&self, full_text: &str) {
        let halo_json = json!({
            "halo_id": "weakness_briefing",
            "page_id": self.page_id,
            "preset_id": "builtin.emerald_tutor",
            "context_excerpt": "",
            "response_markdown": full_text,
            "citations": extract_verified_citations(full_text, &self.allowed_citations),
            "collapsed": false,
            "fused": false,
            "created_at_utc": now_utc_ms(),
        });
        self.callback
            .on_complete(full_text.to_owned(), halo_json.to_string());
    }

    fn on_error(&self, err: &SaltError) {
        forward_stream_error(self.callback.as_ref(), err);
    }
}

fn forward_stream_error(callback: &dyn HaloStreamCallback, err: &SaltError) {
    let code = match err {
        SaltError::PrivacyBlocked { .. } => "PRIVACY_BLOCKED",
        SaltError::Cancelled => "CANCELLED",
        SaltError::SecretNotFound(_) => "SECRET_NOT_FOUND",
        _ => "ROUTER_ERROR",
    };
    callback.on_error(code.into(), redact_sensitive_text(&err.to_string()));
}

/// Handle returned to UI for immediately cancelling an active Salt Halo AI stream.
#[derive(uniffi::Object)]
pub struct HaloCancelHandle {
    token: CancellationToken,
}

#[uniffi::export]
impl HaloCancelHandle {
    pub fn cancel(&self) {
        self.token.cancel();
    }

    pub fn is_cancelled(&self) -> bool {
        self.token.is_cancelled()
    }
}

#[derive(Serialize)]
struct LanNodeInfoJson {
    device_id: String,
    host_ip: String,
    port: u16,
    fingerprint: String,
    pairing_token: String,
    pairing_pin: String,
    pairing_expires_at_utc: i64,
}

#[derive(Serialize)]
struct StrokeIngestResponse {
    stroke_id: String,
    mesh: salt_types::TessellatedMesh,
    render_stroke: salt_types::RenderStroke,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum InboxKind {
    QuickText,
    PhotoNote,
    VoiceMemo,
    WebClip,
}

impl From<InboxKind> for salt_types::InboxKind {
    fn from(v: InboxKind) -> Self {
        match v {
            InboxKind::QuickText => salt_types::InboxKind::QuickText,
            InboxKind::PhotoNote => salt_types::InboxKind::PhotoNote,
            InboxKind::VoiceMemo => salt_types::InboxKind::VoiceMemo,
            InboxKind::WebClip => salt_types::InboxKind::WebClip,
        }
    }
}

impl From<salt_types::InboxKind> for InboxKind {
    fn from(v: salt_types::InboxKind) -> Self {
        match v {
            salt_types::InboxKind::QuickText => InboxKind::QuickText,
            salt_types::InboxKind::PhotoNote => InboxKind::PhotoNote,
            salt_types::InboxKind::VoiceMemo => InboxKind::VoiceMemo,
            salt_types::InboxKind::WebClip => InboxKind::WebClip,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct InboxCaptureInput {
    pub kind: InboxKind,
    pub text_note: Option<String>,
    pub primary_media_bytes: Option<Vec<u8>>,
    pub primary_media_ext: Option<String>,
    pub thumb_webp_bytes: Option<Vec<u8>>,
    pub audio_duration_ms: u32,
    pub is_private: bool,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct InboxItemView {
    pub inbox_id: String,
    pub kind: InboxKind,
    pub created_at_utc: i64,
    pub is_private: bool,
    pub state: String,
    pub text_note: Option<String>,
    pub transcript_text: Option<String>,
    pub summary_text: Option<String>,
    pub auto_tags: Vec<String>,
    pub transcript_status: String,
    pub thumb_asset_path: Option<String>,
    pub primary_asset_path: Option<String>,
    pub audio_duration_ms: u32,
    pub consumed_page_id: Option<String>,
    pub consumed_block_id: Option<String>,
}

impl From<InboxItem> for InboxItemView {
    fn from(it: InboxItem) -> Self {
        let primary_asset_path = match it.kind {
            salt_types::InboxKind::VoiceMemo => it.payload.audio_asset_rel_path,
            _ => it.payload.image_asset_rel_path,
        };
        Self {
            inbox_id: it.inbox_id,
            kind: it.kind.into(),
            created_at_utc: it.created_at_utc,
            is_private: it.is_private,
            state: it.state.as_str().to_string(),
            text_note: it.payload.text_note,
            transcript_text: it.ai_enrichment.transcript_text,
            summary_text: it.ai_enrichment.summary_text,
            auto_tags: it.ai_enrichment.auto_tags,
            transcript_status: it.ai_enrichment.transcript_status.as_str().to_string(),
            thumb_asset_path: it.payload.thumb_asset_rel_path,
            primary_asset_path,
            audio_duration_ms: it.payload.audio_duration_ms,
            consumed_page_id: it.consumption.consumed_page_id,
            consumed_block_id: it.consumption.consumed_block_id,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ReviewCardView {
    pub card_id: String,
    pub page_id: String,
    pub anchor_halo_id: Option<String>,
    pub front: String,
    pub back: String,
    pub stability: f64,
    pub difficulty: f64,
    pub reps: u32,
    pub lapses: u32,
    pub state: u8,
    pub last_review_utc: Option<i64>,
    pub due_at_utc: i64,
    pub retrievability: f64,
    pub source_page_title: String,
    pub slice_asset_path: Option<String>,
    pub context_excerpt: Option<String>,
    pub material_id: Option<String>,
    pub material_source_ref_id: Option<String>,
    pub material_page_index: Option<u32>,
}

impl From<salt_types::ReviewCardView> for ReviewCardView {
    fn from(v: salt_types::ReviewCardView) -> Self {
        Self {
            card_id: v.card_id,
            page_id: v.page_id,
            anchor_halo_id: v.anchor_halo_id,
            front: v.front,
            back: v.back,
            stability: v.stability,
            difficulty: v.difficulty,
            reps: v.reps,
            lapses: v.lapses,
            state: v.state,
            last_review_utc: v.last_review_utc,
            due_at_utc: v.due_at_utc,
            retrievability: v.retrievability,
            source_page_title: v.source_page_title,
            slice_asset_path: v.slice_asset_path,
            context_excerpt: v.context_excerpt,
            material_id: v.material_id,
            material_source_ref_id: v.material_source_ref_id,
            material_page_index: v.material_page_index,
        }
    }
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct MicroSessionPlan {
    pub session_id: String,
    pub budget_seconds: u32,
    pub estimated_seconds: u32,
    pub cards: Vec<ReviewCardView>,
    pub total_due_count: u32,
}

impl From<salt_types::MicroSessionPlan> for MicroSessionPlan {
    fn from(p: salt_types::MicroSessionPlan) -> Self {
        Self {
            session_id: p.session_id,
            budget_seconds: p.budget_seconds,
            estimated_seconds: p.estimated_seconds,
            cards: p.cards.into_iter().map(Into::into).collect(),
            total_due_count: p.total_due_count,
        }
    }
}

/// Salt Inbox (盐池) UniFFI service handle (`SaltEngine::inbox()`).
#[derive(uniffi::Object)]
pub struct InboxService {
    vault: Arc<VaultStore>,
    router: Arc<SaltRouter>,
    p2p_node: Arc<Mutex<Option<Arc<LanP2pNode>>>>,
}

#[uniffi::export(async_runtime = "tokio")]
impl InboxService {
    /// Zero-friction capture into Vault-root CRDT `inbox` map in milliseconds.
    pub fn capture_item(&self, input: InboxCaptureInput) -> Result<String, FfiError> {
        let item = self.vault.capture_inbox_item(
            input.kind.into(),
            input.text_note,
            input.primary_media_bytes.as_deref(),
            input.primary_media_ext.as_deref(),
            input.thumb_webp_bytes.as_deref(),
            input.audio_duration_ms,
            input.is_private,
        )?;
        Ok(item.inbox_id)
    }

    pub fn list_items(
        &self,
        include_archived: bool,
        limit: u32,
    ) -> Result<Vec<InboxItemView>, FfiError> {
        let items = self.vault.list_inbox_items(include_archived, limit as usize);
        Ok(items.into_iter().map(Into::into).collect())
    }

    /// Triggers async transcription/OCR/summarization subject to `#private` & `SaltRelay` guard.
    pub async fn enrich_item(&self, inbox_id: String) -> Result<InboxItemView, FfiError> {
        let vault = Arc::clone(&self.vault);
        let router = Arc::clone(&self.router);
        let p2p_slot = Arc::clone(&self.p2p_node);

        GLOBAL_RUNTIME
            .spawn(async move { enrich_inbox_item_impl(vault, router, p2p_slot, inbox_id).await })
            .await
            .map_err(|e| FfiError::Internal {
                detail: format!("Enrichment task failed: {e}"),
            })?
    }

    /// Marks an inbox item as consumed/archived and binds bidirectional provenance to target page/block.
    pub fn consume_into_page(
        &self,
        inbox_id: String,
        target_page_id: String,
        target_block_id: String,
    ) -> Result<(), FfiError> {
        self.vault
            .consume_inbox_into_page(&inbox_id, &target_page_id, &target_block_id)?;
        Ok(())
    }

    pub fn set_private(
        &self,
        inbox_id: String,
        is_private: bool,
    ) -> Result<InboxItemView, FfiError> {
        let updated = self.vault.set_inbox_private(&inbox_id, is_private)?;
        Ok(updated.into())
    }

    pub fn delete_item(&self, inbox_id: String) -> Result<(), FfiError> {
        self.vault.delete_inbox_item(&inbox_id)?;
        Ok(())
    }
}

/// FSRS micro-session scheduler UniFFI service handle (`SaltEngine::intel()`).
#[derive(uniffi::Object)]
pub struct IntelService {
    vault: Arc<VaultStore>,
    intel: Arc<IntelEngine>,
}

#[uniffi::export(async_runtime = "tokio")]
impl IntelService {
    pub async fn build_micro_review_session(
        &self,
        budget_seconds: u32,
        energy_level: u8,
        rescue_mode: bool,
    ) -> Result<MicroSessionPlan, FfiError> {
        self.build_focused_micro_review_session(
            budget_seconds,
            energy_level,
            rescue_mode,
            None,
            None,
        )
        .await
    }

    pub async fn build_focused_micro_review_session(
        &self,
        budget_seconds: u32,
        energy_level: u8,
        rescue_mode: bool,
        focus_page_id: Option<String>,
        focus_tag: Option<String>,
    ) -> Result<MicroSessionPlan, FfiError> {
        let vault = Arc::clone(&self.vault);
        let intel = Arc::clone(&self.intel);
        GLOBAL_RUNTIME
            .spawn_blocking(move || {
                intel.build_focused_micro_review_plan(
                    &vault,
                    budget_seconds,
                    energy_level,
                    rescue_mode,
                    focus_page_id.as_deref(),
                    focus_tag.as_deref(),
                    None,
                )
            })
            .await
            .map_err(|e| FfiError::Internal {
                detail: format!("Micro session task failed: {e}"),
            })?
            .map(Into::into)
            .map_err(Into::into)
    }

    pub async fn build_material_review_session(
        &self,
        request_json: String,
    ) -> Result<MicroSessionPlan, FfiError> {
        let req: salt_types::MaterialReviewSessionRequest = serde_json::from_str(&request_json)
            .map_err(|e| FfiError::InvalidInput {
                detail: format!("Invalid material review request: {e}"),
            })?;
        let vault = Arc::clone(&self.vault);
        let intel = Arc::clone(&self.intel);
        GLOBAL_RUNTIME
            .spawn_blocking(move || {
                intel.build_review_plan_for_scope(
                    &vault,
                    &salt_types::ReviewScope::Material {
                        material_id: req.material_id,
                        source_hash: req.source_hash,
                        page_ranges: req.page_ranges,
                    },
                    req.budget_seconds,
                    req.energy_level,
                    req.rescue_mode,
                    req.as_of_utc_ms,
                )
            })
            .await
            .map_err(|e| FfiError::Internal {
                detail: format!("Material micro session task failed: {e}"),
            })?
            .map(Into::into)
            .map_err(Into::into)
    }
}

/// Main SaltNote core facade exposed to Android & Desktop Compose Multiplatform apps.
#[derive(uniffi::Object)]
pub struct SaltEngine {
    intel: Arc<IntelEngine>,
    router: Arc<SaltRouter>,
    secrets: Arc<dyn SecretResolver>,
    spatial_cache: Arc<RwLock<HashMap<(String, String), CanvasSpatialIndex>>>,
    p2p_node: Arc<Mutex<Option<Arc<LanP2pNode>>>>,
    webdav_sync_lock: Mutex<()>,
    workflows: Arc<salt_workflow::WorkflowStore>,
    history: Arc<salt_workflow::HistoryStore>,
    workflow_tasks: workflow::WorkflowTasks,
    readers: salt_workflow::ReaderManager,
    study_tasks: reader::StudyTasks,
    recall_previews: recall::RecallPreviewStore,
    vault_session_id: String,
    exam_ai: exam::ExamAiRuntime,
    intel_listener: Mutex<Option<tokio::task::JoinHandle<()>>>,
    // Keep `vault` last so SQLite/reader/workflow handles drop before `writer.lock` releases.
    vault: Arc<VaultStore>,
}

impl Drop for SaltEngine {
    fn drop(&mut self) {
        self.recall_previews.clear();
        self.exam_ai.clear();
        self.workflow_tasks.cancel_all();
        self.shutdown_pdf_readers();
        self.stop_lan_p2p();
        self.intel.shutdown_background_listener();
        if let Some(handle) = self.intel_listener.lock().take() {
            handle.abort();
            match tokio::runtime::Handle::try_current() {
                Err(_) => {
                    let _ = GLOBAL_RUNTIME.block_on(handle);
                }
                Ok(rt) if rt.runtime_flavor() == tokio::runtime::RuntimeFlavor::MultiThread => {
                    tokio::task::block_in_place(|| {
                        let _ = GLOBAL_RUNTIME.block_on(handle);
                    });
                }
                Ok(_) => {}
            }
        }
    }
}

#[uniffi::export]
impl SaltEngine {
    #[uniffi::constructor]
    pub fn open(
        vault_path: String,
        device_name: String,
        secret_store: Box<dyn PlatformSecretStore>,
    ) -> Result<Arc<Self>, FfiError> {
        let inspection = salt_crdt::inspect_vault(std::path::Path::new(&vault_path))?;
        if inspection.blocking_errors.iter().any(|code| code.starts_with("unsupported")) {
            return Err(SaltError::UnsupportedFormat("Vault or database format requires a newer version".into()).into());
        }
        if !inspection.blocking_errors.is_empty() {
            return Err(SaltError::VerificationFailed("Vault preflight failed".into()).into());
        }
        let vault = Arc::new(VaultStore::open(&vault_path, Some(device_name))?);
        let workflows = Arc::new(salt_workflow::WorkflowStore::open(&vault)?);
        let history = Arc::new(salt_workflow::HistoryStore::open(&vault)?);
        let intel = Arc::new(IntelEngine::open(vault.paths().sqlite_path())?);
        intel.rebuild_from_vault(&vault)?;

        let _guard = GLOBAL_RUNTIME.enter();
        let intel_listener = intel.spawn_background_listener(Arc::clone(&vault));

        let secrets: Arc<dyn SecretResolver> = Arc::new(FfiSecretBridge {
            inner: secret_store,
        });
        let router = Arc::new(SaltRouter::new(Arc::clone(&secrets))?);

        Ok(Arc::new(Self {
            vault,
            intel,
            router,
            secrets,
            spatial_cache: Arc::new(RwLock::new(HashMap::new())),
            p2p_node: Arc::new(Mutex::new(None)),
            webdav_sync_lock: Mutex::new(()),
            readers: salt_workflow::ReaderManager::new(Arc::clone(&workflows)),
            study_tasks: reader::StudyTasks::default(),
            recall_previews: recall::RecallPreviewStore::default(),
            vault_session_id: format!("vsess_{}", new_ulid()),
            exam_ai: exam::ExamAiRuntime::default(),
            intel_listener: Mutex::new(Some(intel_listener)),
            workflows,
            history,
            workflow_tasks: workflow::WorkflowTasks::default(),
        }))
    }

    pub fn inbox(&self) -> Arc<InboxService> {
        Arc::new(InboxService {
            vault: Arc::clone(&self.vault),
            router: Arc::clone(&self.router),
            p2p_node: Arc::clone(&self.p2p_node),
        })
    }

    pub fn intel(&self) -> Arc<IntelService> {
        Arc::new(IntelService {
            vault: Arc::clone(&self.vault),
            intel: Arc::clone(&self.intel),
        })
    }

    // ------------------------------------------------------------------------
    // Vault & Page Operations
    // ------------------------------------------------------------------------

    pub fn get_sync_revision(&self) -> u64 {
        self.vault.sync_revision()
    }

    pub fn get_inbox_sync_revision(&self) -> u64 {
        self.vault.inbox_sync_revision()
    }

    pub fn get_device_state_json(&self) -> String {
        serde_json::to_string(&self.vault.device_state()).unwrap_or_else(|_| "{}".into())
    }

    pub fn list_pages_json(&self) -> String {
        serde_json::to_string(&self.vault.list_pages()).unwrap_or_else(|_| "[]".into())
    }

    pub fn ensure_welcome_page_json(&self) -> Result<String, FfiError> {
        let meta = self.vault.ensure_welcome_page()?;
        self.intel.rebuild_from_vault(&self.vault)?;
        Ok(serde_json::to_string(&meta).unwrap_or_else(|_| "{}".into()))
    }

    pub fn create_page(
        &self,
        title: String,
        mode: String,
        is_private: bool,
        tags_json: String,
        initial_markdown: String,
    ) -> Result<String, FfiError> {
        let page_mode = parse_page_mode(&mode);
        let tags: Vec<String> = serde_json::from_str(&tags_json).unwrap_or_default();
        let meta = self
            .vault
            .create_page(title, page_mode, is_private, tags, &initial_markdown)?;
        self.reindex_page_in_intel(&meta.page_id);
        Ok(serde_json::to_string(&meta).unwrap_or_else(|_| "{}".into()))
    }

    pub fn get_page_snapshot_json(&self, page_id: String) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        Ok(serde_json::to_string(&snap).unwrap_or_else(|_| "{}".into()))
    }

    pub fn update_page_meta(
        &self,
        page_id: String,
        title: Option<String>,
        mode: Option<String>,
        is_private: Option<bool>,
        tags_json: Option<String>,
    ) -> Result<String, FfiError> {
        let page_mode = mode.as_deref().map(parse_page_mode);
        let tags = tags_json.and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok());
        let meta = self
            .vault
            .update_page_meta(&page_id, title, page_mode, is_private, tags)?;
        self.reindex_page_in_intel(&page_id);
        Ok(serde_json::to_string(&meta).unwrap_or_else(|_| "{}".into()))
    }

    pub fn update_page_body(&self, page_id: String, markdown: String) -> Result<(), FfiError> {
        self.vault.update_page_body(&page_id, &markdown)?;
        self.reindex_page_in_intel(&page_id);
        Ok(())
    }

    pub fn create_page_canvas(
        &self,
        page_id: String,
        title: Option<String>,
    ) -> Result<String, FfiError> {
        let canvas = self.vault.create_page_canvas(&page_id, title)?;
        Ok(serde_json::to_string(&canvas).unwrap_or_else(|_| "{}".into()))
    }

    pub fn rename_page_canvas(
        &self,
        page_id: String,
        canvas_id: String,
        title: String,
    ) -> Result<(), FfiError> {
        self.vault.rename_page_canvas(&page_id, &canvas_id, title)?;
        Ok(())
    }

    pub fn delete_page_canvas(&self, page_id: String, canvas_id: String) -> Result<(), FfiError> {
        self.vault.delete_page_canvas(&page_id, &canvas_id)?;
        self.spatial_cache.write().remove(&(page_id, canvas_id));
        Ok(())
    }

    pub fn create_page_document(
        &self,
        page_id: String,
        title: Option<String>,
        initial_markdown: String,
    ) -> Result<String, FfiError> {
        let doc = self
            .vault
            .create_page_document(&page_id, title, &initial_markdown)?;
        self.reindex_page_in_intel(&page_id);
        Ok(serde_json::to_string(&doc).unwrap_or_else(|_| "{}".into()))
    }

    pub fn update_page_document_body(
        &self,
        page_id: String,
        doc_id: String,
        markdown: String,
    ) -> Result<(), FfiError> {
        self.vault
            .update_page_document_body(&page_id, &doc_id, &markdown)?;
        self.reindex_page_in_intel(&page_id);
        Ok(())
    }

    pub fn rename_page_document(
        &self,
        page_id: String,
        doc_id: String,
        title: String,
    ) -> Result<(), FfiError> {
        self.vault.rename_page_document(&page_id, &doc_id, title)?;
        self.reindex_page_in_intel(&page_id);
        Ok(())
    }

    pub fn delete_page_document(&self, page_id: String, doc_id: String) -> Result<(), FfiError> {
        self.vault.delete_page_document(&page_id, &doc_id)?;
        self.reindex_page_in_intel(&page_id);
        Ok(())
    }

    #[allow(clippy::too_many_arguments)]
    pub fn add_page_material_local_link_json(
        &self,
        page_id: String,
        title: Option<String>,
        file_name: String,
        file_ext: String,
        mime_type: Option<String>,
        file_size_bytes: u64,
        local_uri_or_path: String,
        note: String,
    ) -> Result<String, FfiError> {
        let material = self.vault.add_page_material_local_link(
            &page_id,
            title,
            &file_name,
            &file_ext,
            mime_type,
            file_size_bytes,
            &local_uri_or_path,
            &note,
        )?;
        self.reindex_page_in_intel(&page_id);
        to_ffi_json(&material)
    }

    pub fn import_page_material_file_json(
        &self,
        page_id: String,
        source_file_path: String,
        title: Option<String>,
        file_name: Option<String>,
        mime_type: Option<String>,
        note: String,
    ) -> Result<String, FfiError> {
        let material = self.vault.import_page_material_from_file(
            &page_id,
            &source_file_path,
            title,
            file_name,
            mime_type,
            &note,
        )?;
        self.reindex_page_in_intel(&page_id);
        to_ffi_json(&material)
    }

    pub fn convert_material_to_vault_asset_json(
        &self,
        page_id: String,
        material_id: String,
        source_file_path: String,
    ) -> Result<String, FfiError> {
        let material = self.readers.update_material_source(&material_id, || {
            self.vault.convert_material_to_vault_asset(&page_id, &material_id, &source_file_path)
        })?;
        self.reindex_page_in_intel(&page_id);
        to_ffi_json(&material)
    }

    pub fn rebind_local_material_link(
        &self,
        material_id: String,
        local_uri_or_path: String,
    ) -> Result<(), FfiError> {
        self.readers.update_material_source(&material_id, || {
            self.vault.rebind_local_material_link(&material_id, &local_uri_or_path)
        })?;
        Ok(())
    }

    pub fn update_page_material_json(
        &self,
        page_id: String,
        material_id: String,
        title: Option<String>,
        note: Option<String>,
    ) -> Result<String, FfiError> {
        let material = self
            .vault
            .update_page_material(&page_id, &material_id, title, note)?;
        self.reindex_page_in_intel(&page_id);
        to_ffi_json(&material)
    }

    pub fn delete_page_material(
        &self,
        page_id: String,
        material_id: String,
    ) -> Result<(), FfiError> {
        self.readers.update_material_source(&material_id, || {
            self.vault.delete_page_material(&page_id, &material_id)
        })?;
        self.reindex_page_in_intel(&page_id);
        Ok(())
    }

    pub fn list_page_materials_json(&self, page_id: String) -> Result<String, FfiError> {
        to_ffi_json(&self.vault.list_page_materials(&page_id)?)
    }

    pub fn list_all_materials_json(&self) -> Result<String, FfiError> {
        to_ffi_json(&self.vault.list_all_materials())
    }

    pub fn get_ui_prefs_json(&self) -> String {
        let prefs = self.vault.load_ui_prefs();
        serde_json::to_string(&prefs).unwrap_or_else(|_| "{}".into())
    }

    pub fn save_ui_prefs_json(&self, prefs_json: String) -> Result<(), FfiError> {
        let prefs: LocalUiPrefs =
            serde_json::from_str(&prefs_json).map_err(|e| FfiError::InvalidInput {
                detail: e.to_string(),
            })?;
        self.vault.save_ui_prefs(&prefs)?;
        Ok(())
    }

    pub fn record_page_visit_json(
        &self,
        page_id: String,
        mode: Option<String>,
        canvas_id: Option<String>,
        doc_id: Option<String>,
    ) -> Result<String, FfiError> {
        let updated = self.vault.record_page_visit(
            &page_id,
            mode.as_deref(),
            canvas_id.as_deref(),
            doc_id.as_deref(),
        )?;
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    pub fn record_card_visit_json(
        &self,
        card_id: String,
        page_id: String,
    ) -> Result<String, FfiError> {
        let updated = self.vault.record_card_visit(&card_id, &page_id)?;
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    pub fn delete_page(&self, page_id: String) -> Result<(), FfiError> {
        // Section 8.1 / 8.2: capture mandatory PreDelete snapshot before committing tombstone!
        let _ = self.history.record_snapshot(
            &self.vault,
            &page_id,
            salt_types::VersionObjectKind::Page,
            &page_id,
            salt_types::VersionSnapshotReason::PreDelete,
            Some("Pre-delete snapshot".into()),
            false,
        );
        self.vault.delete_page(&page_id)?;
        self.reindex_page_in_intel(&page_id);
        self.spatial_cache
            .write()
            .retain(|(pid, _), _| pid != &page_id);
        Ok(())
    }

    pub fn flush_deltas(&self) -> Result<u32, FfiError> {
        let entries = self.vault.flush_all_dirty_deltas()?;
        Ok(entries.len() as u32)
    }

    pub fn export_markdown_backup(&self, target_dir: String) -> Result<u32, FfiError> {
        let count = self.vault.export_markdown_backup(target_dir)?;
        Ok(count)
    }

    // ------------------------------------------------------------------------
    // Low-Latency Canvas & Ink Pipeline
    // ------------------------------------------------------------------------

    /// Ingests raw 16-byte little-endian point buffer (`f32 x, f32 y, f32 pressure, u32 dt_ms`),
    /// runs One-Euro Filter + delta compression + Loro WAL commit + R-Tree indexing + tessellation.
    pub fn ingest_raw_stroke(
        &self,
        page_id: String,
        canvas_id: String,
        brush_kind: String,
        color_argb: u32,
        base_width: f32,
        raw_points_le: Vec<u8>,
    ) -> Result<String, FfiError> {
        let brush = parse_brush_kind(&brush_kind);
        let (stroke, mesh, render_stroke) =
            ingest_raw_stroke_bytes(&raw_points_le, brush, color_argb, base_width, None)?;
        self.vault.add_stroke(&page_id, &canvas_id, &stroke)?;

        let mut cache = self.spatial_cache.write();
        if let Some(index) = cache.get_mut(&(page_id.clone(), canvas_id.clone())) {
            index.insert_stroke(stroke.stroke_id.clone(), stroke.bbox);
        }

        let resp = StrokeIngestResponse {
            stroke_id: stroke.stroke_id,
            mesh,
            render_stroke,
        };
        Ok(serde_json::to_string(&resp).unwrap_or_else(|_| "{}".into()))
    }

    /// Queries viewport-visible strokes via R-Tree and returns WYSIWYG high-precision vector strokes.
    pub fn get_canvas_strokes(
        &self,
        page_id: String,
        canvas_id: String,
        min_x: f32,
        min_y: f32,
        max_x: f32,
        max_y: f32,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let Some(canvas) = snap.canvases.into_iter().find(|c| c.canvas_id == canvas_id) else {
            return Ok("[]".into());
        };

        let index = self.ensure_spatial_index(&page_id, &canvas);
        let viewport = RectF {
            min_x,
            min_y,
            max_x,
            max_y,
        };
        let visible_ids: std::collections::HashSet<String> = index
            .query_rect(viewport)
            .into_iter()
            .map(|item| item.id.clone())
            .collect();

        let transforms: HashMap<&str, &StrokeTransform> = canvas
            .transforms
            .iter()
            .map(|t| (t.stroke_id.as_str(), t))
            .collect();

        let mut strokes = Vec::new();
        for stroke in &canvas.strokes {
            if !visible_ids.contains(&stroke.stroke_id) {
                continue;
            }
            let tr = transforms.get(stroke.stroke_id.as_str()).copied();
            if tr.map(|t| t.deleted).unwrap_or(false) {
                continue;
            }
            strokes.push(build_render_stroke(stroke, tr));
        }

        Ok(serde_json::to_string(&strokes).unwrap_or_else(|_| "[]".into()))
    }

    /// Queries viewport-visible strokes via R-Tree and returns LOD-tessellated triangle strip meshes.
    pub fn get_canvas_meshes(
        &self,
        page_id: String,
        canvas_id: String,
        min_x: f32,
        min_y: f32,
        max_x: f32,
        max_y: f32,
        lod_zoom: f32,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let Some(canvas) = snap.canvases.into_iter().find(|c| c.canvas_id == canvas_id) else {
            return Ok("[]".into());
        };

        let index = self.ensure_spatial_index(&page_id, &canvas);
        let viewport = RectF {
            min_x,
            min_y,
            max_x,
            max_y,
        };
        let visible_ids: std::collections::HashSet<String> = index
            .query_rect(viewport)
            .into_iter()
            .map(|item| item.id.clone())
            .collect();

        let transforms: HashMap<&str, &StrokeTransform> = canvas
            .transforms
            .iter()
            .map(|t| (t.stroke_id.as_str(), t))
            .collect();

        let mut meshes = Vec::new();
        for stroke in &canvas.strokes {
            if !visible_ids.contains(&stroke.stroke_id) {
                continue;
            }
            let tr = transforms.get(stroke.stroke_id.as_str()).copied();
            if tr.map(|t| t.deleted).unwrap_or(false) {
                continue;
            }
            meshes.push(tessellate_stroke(stroke, tr, lod_zoom));
        }

        Ok(serde_json::to_string(&meshes).unwrap_or_else(|_| "[]".into()))
    }

    pub fn erase_strokes_at(
        &self,
        page_id: String,
        canvas_id: String,
        x: f32,
        y: f32,
        radius: f32,
    ) -> Result<Vec<String>, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let Some(canvas) = snap.canvases.into_iter().find(|c| c.canvas_id == canvas_id) else {
            return Ok(Vec::new());
        };
        let index = self.ensure_spatial_index(&page_id, &canvas);
        let candidate_ids: std::collections::HashSet<String> = index
            .query_eraser_hits(x, y, radius)
            .into_iter()
            .collect();
        if candidate_ids.is_empty() {
            return Ok(Vec::new());
        }

        let transforms: HashMap<&str, &StrokeTransform> = canvas
            .transforms
            .iter()
            .map(|t| (t.stroke_id.as_str(), t))
            .collect();

        let mut hits = Vec::new();
        for stroke in &canvas.strokes {
            if !candidate_ids.contains(&stroke.stroke_id) {
                continue;
            }
            let tr = transforms.get(stroke.stroke_id.as_str()).copied();
            if tr.map(|t| t.deleted).unwrap_or(false) {
                continue;
            }
            let render = build_render_stroke(stroke, tr);
            let effective_r = radius + (render.base_width * 0.5).max(2.0);
            if stroke_hits_circle(&render.points_xyp, x, y, effective_r) {
                hits.push(stroke.stroke_id.clone());
            }
        }

        let now = now_utc_ms();
        for sid in &hits {
            self.vault.upsert_stroke_transform(
                &page_id,
                &canvas_id,
                &StrokeTransform {
                    stroke_id: sid.clone(),
                    tx: 0.0,
                    ty: 0.0,
                    scale_x: 1.0,
                    scale_y: 1.0,
                    deleted: true,
                    updated_at_utc: now,
                },
            )?;
        }
        if !hits.is_empty() {
            self.spatial_cache
                .write()
                .remove(&(page_id, canvas_id));
        }
        Ok(hits)
    }

    pub fn insert_canvas_image(
        &self,
        page_id: String,
        canvas_id: String,
        raw_image_bytes: Vec<u8>,
        x: f32,
        y: f32,
        max_width: f32,
    ) -> Result<String, FfiError> {
        let (hash, rel_path, webp_bytes, w, h) = prepare_image_asset_webp(&raw_image_bytes)?;
        self.vault.store_asset_bytes(&rel_path, &webp_bytes)?;

        let fw = (w.max(1)) as f32;
        let fh = (h.max(1)) as f32;
        let max_dim = max_width.clamp(120.0, 480.0);
        let long_edge = fw.max(fh);
        let scale = if long_edge > max_dim {
            max_dim / long_edge
        } else if long_edge < 120.0 {
            160.0 / long_edge
        } else {
            1.0
        };
        let display_w = (fw * scale).max(48.0);
        let display_h = (fh * scale).max(48.0);

        let node = CanvasImageNode {
            image_id: new_ulid(),
            asset_hash: hash,
            asset_rel_path: rel_path,
            x,
            y,
            width: display_w,
            height: display_h,
            deleted: false,
            updated_at_utc: now_utc_ms(),
        };
        self.vault.upsert_canvas_image(&page_id, &canvas_id, &node)?;
        self.spatial_cache
            .write()
            .remove(&(page_id, canvas_id));

        Ok(serde_json::to_string(&node).unwrap_or_else(|_| "{}".into()))
    }

    pub fn update_canvas_image_transform(
        &self,
        page_id: String,
        canvas_id: String,
        image_id: String,
        x: f32,
        y: f32,
        width: f32,
        height: f32,
        deleted: bool,
    ) -> Result<String, FfiError> {
        let updated = self.vault.update_canvas_image_transform(
            &page_id, &canvas_id, &image_id, x, y, width, height, deleted,
        )?;
        self.spatial_cache
            .write()
            .remove(&(page_id, canvas_id));
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    // ------------------------------------------------------------------------
    // Salt Halo (随手圈) & BYOK Multimodal AI
    // ------------------------------------------------------------------------

    pub fn get_halo_presets_json(&self) -> Result<String, FfiError> {
        let presets = self.vault.load_halo_presets()?;
        Ok(serde_json::to_string(&presets).unwrap_or_else(|_| "[]".into()))
    }

    pub fn trigger_canvas_halo(
        &self,
        page_id: String,
        canvas_id: String,
        preset_id: String,
        lasso_points_le: Vec<u8>,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let presets = self.vault.load_halo_presets()?;
        let preset = presets
            .into_iter()
            .find(|p| p.preset_id == preset_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("Halo preset {preset_id} not found"),
            })?;

        let raw_lasso = decode_raw_points_le(&lasso_points_le)?;
        let poly: Vec<(f32, f32)> = raw_lasso.iter().map(|p| (p.x, p.y)).collect();

        let canvas = snap
            .canvases
            .iter()
            .find(|c| c.canvas_id == canvas_id)
            .cloned()
            .unwrap_or(CanvasSnapshot {
                canvas_id: canvas_id.clone(),
                title: String::new(),
                sort_order: 0,
                created_at_utc: 0,
                is_inline: canvas_id.starts_with("inline-"),
                deleted: false,
                strokes: vec![],
                transforms: vec![],
                images: vec![],
            });
        let index = self.ensure_spatial_index(&page_id, &canvas);
        let selection = index.resolve_lasso_selection(&poly, 0.12)?;

        let need_webp = preset.vision_policy == VisionPolicy::ForceWebpSlice
            || selection.has_handwriting_or_image;

        let halo_id = new_ulid();
        let mut slice_cache_path = None;
        let mut slice_asset_rel_path = None;
        let webp_slice = if need_webp {
            let dense = snap.meta.mode == PageMode::Study
                || preset.vision_policy == VisionPolicy::ForceWebpSlice;
            let bytes = render_canvas_slice_webp(
                &canvas,
                selection.padded_bbox,
                Some(&self.vault.paths().root),
                dense,
            )?;
            let slice_path = self
                .vault
                .paths()
                .slices_cache_dir()
                .join(format!("{halo_id}.webp"));
            let _ = std::fs::write(&slice_path, &bytes);
            slice_cache_path = Some(slice_path.to_string_lossy().to_string());

            // Persist a content-addressed copy under `assets/` so mobile commute review sees the slice!
            let (_, rel_path) = content_addressed_asset_rel_path(&bytes, "webp");
            let _ = self.vault.store_asset_bytes(&rel_path, &bytes);
            slice_asset_rel_path = Some(rel_path);
            Some(bytes)
        } else {
            None
        };

        let context_markdown = extract_markdown_context(&snap.body_markdown, None);
        let provider = self.resolve_provider(provider_id.as_deref(), webp_slice.is_some())?;
        let output_language = self.resolve_effective_output_language(output_language_hint.as_deref());

        // Enforce privacy guard synchronously too so caller gets immediate error if blocked
        SaltRouter::enforce_privacy_guard(snap.meta.is_private, &provider)?;

        // Smart non-overlapping initial pin placement around padded_bbox
        let (pin_x, pin_y) = pick_non_overlapping_pin(
            selection.padded_bbox,
            &snap.halos,
            &canvas_id,
        );

        let base_halo = HaloAnnotation {
            halo_id: halo_id.clone(),
            page_id: page_id.clone(),
            canvas_id: Some(canvas_id),
            doc_id: None,
            preset_id: preset.preset_id.clone(),
            anchor_bbox: Some(selection.padded_bbox),
            anchor_text_offset: None,
            pin_x: Some(pin_x),
            pin_y: Some(pin_y),
            slice_cache_path,
            slice_asset_rel_path,
            context_excerpt: context_markdown.clone(),
            response_markdown: String::new(),
            source_is_private: snap.meta.is_private,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        let query_text = context_markdown.clone();
        let req = HaloInferenceRequest {
            page_is_private: snap.meta.is_private,
            preset,
            context_markdown,
            user_prompt_extra: None,
            webp_slice,
            output_language,
        };
        self.stream_initial_halo(base_halo, provider, req, &query_text, callback)
    }

    pub fn trigger_text_halo(
        &self,
        page_id: String,
        preset_id: String,
        anchor_offset: u32,
        selected_text: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        self.trigger_text_halo_in_doc(
            page_id,
            MAIN_DOC_ID.to_string(),
            preset_id,
            anchor_offset,
            selected_text,
            provider_id,
            output_language_hint,
            callback,
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn trigger_text_halo_in_doc(
        &self,
        page_id: String,
        doc_id: String,
        preset_id: String,
        anchor_offset: u32,
        selected_text: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let presets = self.vault.load_halo_presets()?;
        let preset = presets
            .into_iter()
            .find(|p| p.preset_id == preset_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("Halo preset {preset_id} not found"),
            })?;

        let target_doc = snap
            .documents
            .iter()
            .find(|d| d.doc_id == doc_id)
            .or_else(|| snap.documents.iter().find(|d| d.doc_id == MAIN_DOC_ID))
            .or_else(|| snap.documents.first());
        let resolved_doc_id = target_doc
            .map(|d| d.doc_id.clone())
            .unwrap_or_else(|| MAIN_DOC_ID.to_string());
        let doc_body = target_doc
            .map(|d| d.body_markdown.as_str())
            .unwrap_or(&snap.body_markdown);

        let (context_markdown, user_prompt_extra, excerpt) = if selected_text.trim().is_empty() {
            let mut fallback_context =
                extract_markdown_context(doc_body, Some(anchor_offset as usize));
            if fallback_context.trim().is_empty() {
                let start = doc_body
                    .char_indices()
                    .rev()
                    .nth(319)
                    .map_or(0, |(index, _)| index);
                fallback_context = doc_body[start..].to_owned();
            }
            (fallback_context.clone(), None, fallback_context)
        } else {
            (String::new(), Some(selected_text.clone()), selected_text)
        };
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        let output_language = self.resolve_effective_output_language(output_language_hint.as_deref());
        SaltRouter::enforce_privacy_guard(snap.meta.is_private, &provider)?;

        let halo_id = new_ulid();
        let base_halo = HaloAnnotation {
            halo_id,
            page_id: page_id.clone(),
            canvas_id: None,
            doc_id: Some(resolved_doc_id),
            preset_id: preset.preset_id.clone(),
            anchor_bbox: None,
            anchor_text_offset: Some(anchor_offset),
            pin_x: None,
            pin_y: None,
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: excerpt.clone(),
            response_markdown: String::new(),
            source_is_private: snap.meta.is_private,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        let req = HaloInferenceRequest {
            page_is_private: snap.meta.is_private,
            preset,
            context_markdown,
            user_prompt_extra,
            webp_slice: None,
            output_language,
        };
        self.stream_initial_halo(base_halo, provider, req, &excerpt, callback)
    }

    /// Directly triggers a Salt Halo preset (OCR / Flashcard / Expand) on a Salt Inbox photo
    /// without pasting it onto a canvas first (v0.2-alpha Section 2.4).
    pub fn trigger_inbox_halo(
        &self,
        inbox_id: String,
        page_id: String,
        preset_id: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        let item = self.vault.get_inbox_item(&inbox_id)?;
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let presets = self.vault.load_halo_presets()?;
        let preset = presets
            .into_iter()
            .find(|p| p.preset_id == preset_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("Halo preset {preset_id} not found"),
            })?;

        let img_rel = item
            .payload
            .image_asset_rel_path
            .clone()
            .or(item.payload.thumb_asset_rel_path.clone());
        let webp_slice = img_rel
            .as_deref()
            .and_then(|rel| self.vault.asset_abs_path_checked(rel).ok())
            .and_then(|path| std::fs::read(path).ok());

        let effective_private = snap.meta.is_private || item.is_private;
        let provider = self.resolve_provider(provider_id.as_deref(), webp_slice.is_some())?;
        let output_language = self.resolve_effective_output_language(output_language_hint.as_deref());
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;

        let halo_id = new_ulid();
        let context_markdown = item.payload.text_note.clone().unwrap_or_default();
        let base_halo = HaloAnnotation {
            halo_id,
            page_id: page_id.clone(),
            canvas_id: None,
            doc_id: None,
            preset_id: preset.preset_id.clone(),
            anchor_bbox: None,
            anchor_text_offset: Some(snap.body_markdown.chars().count() as u32),
            pin_x: None,
            pin_y: None,
            slice_cache_path: None,
            slice_asset_rel_path: img_rel,
            context_excerpt: context_markdown.clone(),
            response_markdown: String::new(),
            source_is_private: effective_private,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        let query_text = context_markdown.clone();
        let req = HaloInferenceRequest {
            page_is_private: effective_private,
            preset,
            context_markdown,
            user_prompt_extra: Some("Extracted directly from Salt Inbox item".into()),
            webp_slice,
            output_language,
        };
        self.stream_initial_halo(base_halo, provider, req, &query_text, callback)
    }

    pub fn update_halo_pin(
        &self,
        page_id: String,
        halo_id: String,
        pin_x: f32,
        pin_y: f32,
    ) -> Result<String, FfiError> {
        let updated = self.vault.update_halo_pin(&page_id, &halo_id, pin_x, pin_y)?;
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    #[allow(clippy::too_many_arguments)]
    pub fn reply_halo_thread(
        &self,
        page_id: String,
        halo_id: String,
        user_message: String,
        quick_action: Option<String>,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let halo = find_halo(&snap, &halo_id)?;
        let effective_private = snap.meta.is_private || halo.source_is_private;
        let action = quick_action.as_deref().map(str::trim);
        let effective_prompt = match action {
            Some("next_hint") => "Give the next progressive conceptual hint. Build on the previous hints without jumping to the full final answer.",
            Some("reveal_solution") => "Show the complete step-by-step worked solution and state the final conclusion.",
            Some("example") => "Give one concrete, intuitive example or analogy.",
            Some("simplify") => "Explain the same point in simpler, beginner-friendly terms.",
            Some("quiz") => "Ask one short verification question to test my understanding.",
            _ => user_message.trim(),
        };
        if effective_prompt.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "A message or a recognized quick action is required".into(),
            });
        }

        let webp_slice = halo
            .slice_asset_rel_path
            .as_deref()
            .and_then(|path| self.vault.asset_abs_path_checked(path).ok())
            .and_then(|path| std::fs::read(path).ok())
            .or_else(|| {
                let path = std::fs::canonicalize(halo.slice_cache_path.as_deref()?).ok()?;
                let cache = std::fs::canonicalize(self.vault.paths().slices_cache_dir()).ok()?;
                if !path.starts_with(cache) {
                    return None;
                }
                std::fs::read(path).ok()
            });
        let provider = self.resolve_provider(provider_id.as_deref(), webp_slice.is_some())?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let mut messages = Vec::new();
        let initialized_halo;
        let halo = if halo.thread.is_empty() {
            if halo.response_markdown.is_empty() {
                return Err(FfiError::InvalidInput {
                    detail: "The initial Halo response is not available yet".into(),
                });
            }
            // The existing Halo ID makes legacy initialization idempotent across concurrent replies.
            initialized_halo = self.vault.append_halo_turns(
                &page_id,
                &halo_id,
                Some(halo_turn(HaloTurnRole::User, halo.context_excerpt.clone())),
                HaloTurn {
                    turn_id: halo.halo_id.clone(),
                    role: HaloTurnRole::Assistant,
                    content: halo.response_markdown.clone(),
                    hint_level: 0,
                    citations: halo.citations.clone(),
                    created_at_utc: halo.created_at_utc,
                },
            )?;
            &initialized_halo
        } else {
            halo
        };
        let mut webp_slice = webp_slice;
        messages.extend(halo.thread.iter().map(|turn| ChatMessagePayload {
            role: turn.role,
            text: turn.content.clone(),
            image_webp: if turn.role == HaloTurnRole::User {
                webp_slice.take()
            } else {
                None
            },
        }));
        messages.push(ChatMessagePayload {
            role: HaloTurnRole::User,
            text: effective_prompt.to_owned(),
            image_webp: webp_slice,
        });

        let hint_level = if action == Some("next_hint") {
            halo.thread
                .iter()
                .map(|turn| turn.hint_level)
                .max()
                .unwrap_or(0)
                .saturating_add(1)
        } else {
            0
        };
        let cfg = self.vault.load_router_config()?;
        let query_text = format!("{}\n{}", user_message.trim(), halo.context_excerpt);
        let grounding_chunks = self.grounding_for_query(
            &cfg,
            &query_text,
            Some(&page_id),
            effective_private,
            &provider,
        )?;
        let sink = FfiStreamBridge {
            callback,
            vault: Arc::clone(&self.vault),
            page_id,
            halo_id,
            user_turn_content: Some(
                if user_message.trim().is_empty() {
                    effective_prompt
                } else {
                    user_message.trim()
                }
                .to_owned(),
            ),
            allowed_citations: allowed_citations(&grounding_chunks),
            hint_level,
            append_mode: true,
        };
        let req = LearningChatRequest {
            is_private: effective_private,
            system_prompt: "Continue the tutoring thread. Address the learner's latest request, use their earlier reasoning, and show a full worked solution when requested. Use standard Markdown and LaTeX.".into(),
            messages,
            grounding_chunks,
            output_language: self.resolve_effective_output_language(output_language_hint.as_deref()),
            max_tokens: 2048,
        };
        Ok(self.spawn_learning_chat(provider, req, Arc::new(sink)))
    }

    pub fn crystallize_halo_misconception_cards_json(
        &self,
        page_id: String,
        halo_id: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let halo = find_halo(&snap, &halo_id)?;
        let effective_private = snap.meta.is_private || halo.source_is_private;
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let thread_markdown = if halo.thread.is_empty() {
            halo.response_markdown.clone()
        } else {
            halo.thread
                .iter()
                .map(|turn| {
                    let role = match turn.role {
                        HaloTurnRole::User => "Learner",
                        HaloTurnRole::Assistant => "Tutor",
                    };
                    format!("### {role}\n{}", turn.content)
                })
                .collect::<Vec<_>>()
                .join("\n\n")
        };
        let output_language =
            self.resolve_effective_output_language(output_language_hint.as_deref());
        let drafts = GLOBAL_RUNTIME.block_on(self.router.crystallize_misconception_cards(
            &provider,
            effective_private,
            &thread_markdown,
            &halo.context_excerpt,
            output_language.as_deref(),
        ))?;
        to_ffi_json(&drafts)
    }

    pub fn fuse_halo_into_body(&self, page_id: String, halo_id: String) -> Result<String, FfiError> {
        self.fuse_halo_into_document(page_id, halo_id, None)
    }

    pub fn fuse_halo_into_document(
        &self,
        page_id: String,
        halo_id: String,
        doc_id: Option<String>,
    ) -> Result<String, FfiError> {
        let updated = self
            .vault
            .fuse_halo_into_document(&page_id, &halo_id, doc_id.as_deref())?;
        self.reindex_page_in_intel(&page_id);
        Ok(updated)
    }

    pub fn toggle_halo_collapsed(
        &self,
        page_id: String,
        halo_id: String,
        collapsed: bool,
    ) -> Result<(), FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let mut halo = snap
            .halos
            .into_iter()
            .find(|h| h.halo_id == halo_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("Halo {halo_id} not found"),
            })?;
        halo.collapsed = collapsed;
        self.vault.upsert_halo(&halo)?;
        Ok(())
    }

    pub fn delete_halo(&self, page_id: String, halo_id: String) -> Result<(), FfiError> {
        self.vault.delete_halo(&page_id, &halo_id)?;
        Ok(())
    }

    pub fn parse_flashcard_drafts_json(&self, raw_output: String) -> String {
        let drafts = parse_flashcard_drafts(&raw_output);
        serde_json::to_string(&drafts).unwrap_or_else(|_| "[]".into())
    }

    // ------------------------------------------------------------------------
    // BYOK Router Configuration & Connectivity Verification
    // ------------------------------------------------------------------------

    pub fn get_router_config_json(&self) -> Result<String, FfiError> {
        let cfg = self.vault.load_router_config()?;
        Ok(serde_json::to_string(&cfg).unwrap_or_else(|_| "{}".into()))
    }

    pub fn save_router_config_json(&self, config_json: String) -> Result<(), FfiError> {
        let cfg: RouterConfig =
            serde_json::from_str(&config_json).map_err(|e| FfiError::InvalidInput {
                detail: e.to_string(),
            })?;
        self.vault.save_router_config(&cfg)?;
        if let Some(node) = self.p2p_node.lock().as_ref() {
            node.set_relay_available(cfg.salt_relay_enabled);
        }
        Ok(())
    }

    pub fn test_provider_connection_json(&self, provider_id: String) -> Result<String, FfiError> {
        let cfg = self.vault.load_router_config()?;
        let provider = cfg
            .providers
            .into_iter()
            .find(|p| p.id == provider_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("Provider {provider_id} not found"),
            })?;
        let res = GLOBAL_RUNTIME.block_on(self.router.test_provider_connection(&provider));
        Ok(serde_json::to_string(&res).unwrap_or_else(|_| "{}".into()))
    }

    pub fn discover_provider_models_json(
        &self,
        kind: String,
        base_url: String,
        api_key_ref: String,
        api_key_override: Option<String>,
    ) -> Result<String, FfiError> {
        let kind = match kind.as_str() {
            "open_ai_compatible" => AiProviderKind::OpenAiCompatible,
            "anthropic" => AiProviderKind::Anthropic,
            "gemini" => AiProviderKind::Gemini,
            "ollama_local" => AiProviderKind::OllamaLocal,
            _ => {
                return Err(FfiError::InvalidInput {
                    detail: "Unknown model discovery provider kind".into(),
                })
            }
        };
        let req = ModelDiscoveryRequest {
            kind,
            base_url,
            api_key_ref,
            api_key_override,
        };
        let result = GLOBAL_RUNTIME.block_on(self.router.discover_models(&req))?;
        to_ffi_json(&result)
    }

    // ------------------------------------------------------------------------
    // Local FTS5 Search & FSRS Spaced Repetition
    // ------------------------------------------------------------------------

    pub fn search_notes_json(&self, query: String, limit: u32) -> Result<String, FfiError> {
        let hits = self.intel.search(&query, limit.clamp(1, 100) as usize)?;
        Ok(serde_json::to_string(&hits).unwrap_or_else(|_| "[]".into()))
    }

    pub fn create_flashcard(
        &self,
        page_id: String,
        anchor_halo_id: Option<String>,
        front: String,
        back: String,
    ) -> Result<String, FfiError> {
        self.create_enriched_flashcard(
            page_id,
            anchor_halo_id,
            front,
            back,
            String::new(),
            None,
            None,
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn create_enriched_flashcard(
        &self,
        page_id: String,
        anchor_halo_id: Option<String>,
        front: String,
        back: String,
        card_kind: String,
        hint_text: Option<String>,
        misconception_note: Option<String>,
    ) -> Result<String, FfiError> {
        let card = FlashCard {
            card_id: new_ulid(),
            page_id,
            anchor_halo_id,
            front,
            back,
            created_at_utc: now_utc_ms(),
            archived: false,
            card_kind: if card_kind.trim().is_empty() {
                "standard".into()
            } else {
                card_kind
            },
            hint_text,
            misconception_note,
        };
        self.vault.upsert_card(&card)?;
        self.intel.refresh_card_outputs(&self.vault, &card.page_id)?;
        to_ffi_json(&card)
    }

    pub fn update_flashcard(
        &self,
        page_id: String,
        card_id: String,
        front: String,
        back: String,
    ) -> Result<String, FfiError> {
        let updated = self.vault.update_card(&page_id, &card_id, front, back)?;
        let _ = self.intel.refresh_card_outputs(&self.vault, &page_id);
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    pub fn delete_flashcard(&self, page_id: String, card_id: String) -> Result<(), FfiError> {
        self.vault.delete_card(&page_id, &card_id)?;
        let _ = self.intel.refresh_card_outputs(&self.vault, &page_id);
        Ok(())
    }

    pub fn list_due_cards_json(&self) -> Result<String, FfiError> {
        let due = self.intel.list_due_cards(None)?;
        Ok(serde_json::to_string(&due).unwrap_or_else(|_| "[]".into()))
    }

    pub fn list_all_cards_json(&self) -> Result<String, FfiError> {
        let all = self.intel.list_all_cards()?;
        Ok(serde_json::to_string(&all).unwrap_or_else(|_| "[]".into()))
    }

    pub fn submit_card_review(
        &self,
        page_id: String,
        card_id: String,
        rating: u8,
        duration_ms: u32,
    ) -> Result<String, FfiError> {
        let parsed = ReviewRating::from_u8(rating)?;
        let dev = self.vault.device_state();
        let log = ReviewLog {
            log_id: new_ulid(),
            card_id: card_id.clone(),
            rating: parsed,
            reviewed_at_utc: now_utc_ms(),
            duration_ms,
            device_id: dev.device_id,
            operation_id: None,
        };
        self.vault.append_review_log(&page_id, &log)?;
        let states = self.intel.refresh_card_outputs(&self.vault, &page_id)?;
        let updated = states
            .into_iter()
            .find(|s| s.card_id == card_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: "Card state not found after review".into(),
            })?;
        Ok(serde_json::to_string(&updated).unwrap_or_else(|_| "{}".into()))
    }

    pub fn get_related_notes_json(&self, page_id: String, limit: u32) -> Result<String, FfiError> {
        let notes =
            self.intel
                .find_related_notes(&self.vault, &page_id, limit.clamp(1, 20) as usize)?;
        to_ffi_json(&notes)
    }

    pub fn get_learning_insights_json(&self) -> Result<String, FfiError> {
        to_ffi_json(&self.intel.compute_learning_insights(&self.vault, None)?)
    }

    pub fn request_card_hint_json(
        &self,
        page_id: String,
        card_id: String,
        force_refresh: bool,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let card = find_card(&snap, &card_id)?;
        let effective_private = card_source_is_private(&snap, card);
        if !force_refresh {
            if let Some(hint) = card
                .hint_text
                .as_deref()
                .filter(|hint| !hint.trim().is_empty())
            {
                return Ok(json!({"hint_text": hint, "cached": true}).to_string());
            }
        }
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let output_language =
            self.resolve_effective_output_language(output_language_hint.as_deref());
        let context = card_context_excerpt(&snap, card);
        let hint = GLOBAL_RUNTIME.block_on(self.router.generate_card_hint(
            &provider,
            effective_private,
            &card.front,
            &card.back,
            &context,
            output_language.as_deref(),
        ))?;
        self.vault
            .update_card_hint(&page_id, &card_id, hint.clone())?;
        Ok(json!({"hint_text": hint, "cached": false}).to_string())
    }

    pub fn evaluate_feynman_answer_json(
        &self,
        page_id: String,
        card_id: String,
        user_explanation: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
    ) -> Result<String, FfiError> {
        let user_explanation = user_explanation.trim();
        if user_explanation.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "A learner explanation is required".into(),
            });
        }
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let card = find_card(&snap, &card_id)?;
        let effective_private = card_source_is_private(&snap, card);
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let output_language =
            self.resolve_effective_output_language(output_language_hint.as_deref());
        let context = card_context_excerpt(&snap, card);
        let cfg = self.vault.load_router_config()?;
        let query_text = format!("{}\n{user_explanation}", card.front);
        let grounding_chunks = self.grounding_for_query(
            &cfg,
            &query_text,
            Some(&page_id),
            effective_private,
            &provider,
        )?;
        let evaluation = GLOBAL_RUNTIME.block_on(self.router.evaluate_feynman_recall(
            &provider,
            effective_private,
            &card.front,
            &card.back,
            user_explanation,
            &context,
            &grounding_chunks,
            output_language.as_deref(),
        ))?;
        to_ffi_json(&evaluation)
    }

    pub fn generate_transfer_quiz_json(
        &self,
        page_id: String,
        card_id: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let card = find_card(&snap, &card_id)?;
        let effective_private = card_source_is_private(&snap, card);
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let output_language =
            self.resolve_effective_output_language(output_language_hint.as_deref());
        let context = card_context_excerpt(&snap, card);
        let quiz = GLOBAL_RUNTIME.block_on(self.router.generate_transfer_quiz(
            &provider,
            effective_private,
            &card.front,
            &card.back,
            &context,
            output_language.as_deref(),
        ))?;
        to_ffi_json(&quiz)
    }

    pub fn propose_leech_remediation_json(
        &self,
        page_id: String,
        card_id: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
    ) -> Result<String, FfiError> {
        let snap = self.vault.get_page_snapshot(&page_id)?;
        let card = find_card(&snap, &card_id)?;
        let effective_private = card_source_is_private(&snap, card);
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        SaltRouter::enforce_privacy_guard(effective_private, &provider)?;
        let lapses = self
            .intel
            .list_all_cards()?
            .into_iter()
            .find(|state| state.page_id == page_id && state.card_id == card_id)
            .map_or(0, |state| state.lapses);
        let output_language =
            self.resolve_effective_output_language(output_language_hint.as_deref());
        let context = card_context_excerpt(&snap, card);
        let proposal = GLOBAL_RUNTIME.block_on(self.router.propose_leech_split(
            &provider,
            effective_private,
            &card.front,
            &card.back,
            lapses,
            &context,
            output_language.as_deref(),
        ))?;
        to_ffi_json(&proposal)
    }

    pub fn apply_leech_split_json(
        &self,
        page_id: String,
        original_card_id: String,
        drafts_json: String,
        misconception_note: Option<String>,
    ) -> Result<String, FfiError> {
        let drafts: Vec<FlashcardDraft> =
            serde_json::from_str(&drafts_json).map_err(|err| FfiError::InvalidInput {
                detail: err.to_string(),
            })?;
        let replacements = self.vault.replace_leech_card_with_splits(
            &page_id,
            &original_card_id,
            &drafts,
            misconception_note,
        )?;
        let _ = self.intel.refresh_card_outputs(&self.vault, &page_id);
        to_ffi_json(&replacements)
    }

    pub fn stream_weakness_briefing(
        &self,
        scope_type: String,
        scope_key: String,
        provider_id: Option<String>,
        output_language_hint: Option<String>,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        if !matches!(scope_type.as_str(), "page" | "tag" | "global") {
            return Err(FfiError::InvalidInput {
                detail: format!("Unknown briefing scope {scope_type}"),
            });
        }
        let provider = self.resolve_provider(provider_id.as_deref(), false)?;
        let provider_is_local = is_local_or_rfc1918_endpoint(&provider.base_url);
        let page_id = if scope_type == "page" {
            let meta = self.vault.get_page_meta(&scope_key)?;
            SaltRouter::enforce_privacy_guard(meta.is_private, &provider)?;
            Some(scope_key.as_str())
        } else {
            None
        };
        let scope_tag = normalize_tag(&scope_key);
        let insights = self.intel.compute_learning_insights(&self.vault, None)?;
        if insights.total_cards == 0 {
            return Err(no_briefing_cards());
        }
        let pages: HashMap<_, _> = self
            .vault
            .list_pages()
            .into_iter()
            .map(|page| (page.meta.page_id.clone(), page.meta))
            .collect();
        let now = now_utc_ms();
        let mut private_cards_excluded = false;
        let mut candidates = Vec::new();
        for card in self.intel.list_all_cards()? {
            let leech = is_leech_card(card.reps, card.lapses, card.difficulty);
            if card.last_review_utc.is_none() && !leech {
                continue;
            }
            let Some(meta) = pages.get(&card.page_id) else {
                continue;
            };
            let in_scope = match scope_type.as_str() {
                "page" => meta.page_id == scope_key,
                "tag" => {
                    !scope_tag.is_empty()
                        && meta.tags.iter().any(|tag| normalize_tag(tag) == scope_tag)
                }
                _ => true,
            };
            if !in_scope {
                continue;
            }
            if meta.is_private && !provider_is_local {
                private_cards_excluded = true;
                continue;
            }
            let retrievability = compute_retrievability(card.stability, card.last_review_utc, now);
            candidates.push((card, leech, retrievability));
        }
        candidates.sort_by(|(a, a_leech, a_r), (b, b_leech, b_r)| {
            b_leech
                .cmp(a_leech)
                .then_with(|| a_r.total_cmp(b_r))
                .then_with(|| b.lapses.cmp(&a.lapses))
                .then_with(|| a.card_id.cmp(&b.card_id))
        });

        let mut excerpts = Vec::new();
        let mut query_terms = Vec::new();
        let mut is_private = false;
        let mut snapshots = HashMap::new();
        for (state, leech, retrievability) in candidates {
            let snap = snapshots
                .entry(state.page_id.clone())
                .or_insert_with(|| self.vault.get_page_snapshot(&state.page_id).ok());
            let Some(snap) = snap.as_ref().filter(|snap| !snap.meta.is_deleted) else {
                continue;
            };
            let Ok(card) = find_card(snap, &state.card_id) else {
                continue;
            };
            let card_is_private = card_source_is_private(snap, card);
            if card_is_private && !provider_is_local {
                private_cards_excluded = true;
                continue;
            }
            is_private |= card_is_private;
            query_terms.push(card.front.clone());
            let context = card_context_excerpt(snap, card);
            let context: String = context.chars().take(450).collect();
            excerpts.push(format!(
                "### {}\nQuestion: {}\nAnswer: {}\nLapses: {}\nLeech: {leech}\nRetrievability: {retrievability:.0}%\nSource excerpt: {context}",
                snap.meta.title, card.front, card.back, state.lapses, retrievability = retrievability * 100.0,
            ));
            if excerpts.len() == 6 {
                break;
            }
        }
        if excerpts.is_empty() {
            SaltRouter::enforce_privacy_guard(private_cards_excluded, &provider)?;
            return Err(no_briefing_cards());
        }
        SaltRouter::enforce_privacy_guard(is_private, &provider)?;
        let cfg = self.vault.load_router_config()?;
        let grounding_chunks = self.grounding_for_query(
            &cfg,
            &query_terms.join("\n"),
            page_id,
            is_private,
            &provider,
        )?;
        let sink = FfiBriefingStreamBridge {
            callback,
            page_id: page_id.unwrap_or_default().to_owned(),
            allowed_citations: allowed_citations(&grounding_chunks),
        };
        let req = LearningChatRequest {
            is_private,
            system_prompt: "Write a concise study briefing. Identify the weakest concepts in these reviews, explain what to revisit, and suggest a small sequence of practice steps. Cite relevant supplied Vault notes.".into(),
            messages: vec![ChatMessagePayload {
                role: HaloTurnRole::User,
                text: excerpts.join("\n\n"),
                image_webp: None,
            }],
            grounding_chunks,
            output_language: self.resolve_effective_output_language(output_language_hint.as_deref()),
            max_tokens: 2048,
        };
        Ok(self.spawn_learning_chat(provider, req, Arc::new(sink)))
    }

    pub fn suggest_inbox_target_page_json(&self, inbox_id: String) -> Result<String, FfiError> {
        let item = self.vault.get_inbox_item(&inbox_id)?;
        let query = [
            item.payload.text_note.as_deref(),
            item.ai_enrichment.transcript_text.as_deref(),
            item.ai_enrichment.summary_text.as_deref(),
        ]
        .into_iter()
        .flatten()
        .chain(item.ai_enrichment.auto_tags.iter().map(String::as_str))
        .collect::<Vec<_>>()
        .join("\n");
        to_ffi_json(&self.intel.suggest_target_page_for_text(&query, true)?)
    }

    pub fn sync_vault_embeddings_json(
        &self,
        provider_id: Option<String>,
    ) -> Result<String, FfiError> {
        let cfg = self.vault.load_router_config()?;
        let provider_id = provider_id
            .as_deref()
            .unwrap_or(&cfg.default_embedding_provider)
            .trim();
        if provider_id.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "An embedding provider is required".into(),
            });
        }
        let provider = cfg
            .providers
            .iter()
            .find(|p| p.id == provider_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("AI provider '{provider_id}' is not configured"),
            })?;
        let model = embedding_model(&cfg, provider);
        if model.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "An embedding model is required".into(),
            });
        }
        let allow_private = is_local_or_rfc1918_endpoint(&provider.base_url);
        let chunks = self
            .intel
            .list_chunks_needing_embedding(model, allow_private, 64)?;
        let mut report = EmbeddingSyncReport {
            indexed_chunks: 0,
            skipped_chunks: 0,
            failed_chunks: 0,
            model_id: model.to_owned(),
        };
        for batch in chunks.chunks(16) {
            let texts: Vec<_> = batch.iter().map(|(_, text, _)| text.clone()).collect();
            let embeddings = GLOBAL_RUNTIME.block_on(self.router.embed_texts_with_privacy(
                provider,
                false,
                Some(model),
                &texts,
            ));
            let Ok(embeddings) = embeddings else {
                report.failed_chunks += batch.len() as u32;
                continue;
            };
            for ((chunk_id, _, hash), vector) in batch.iter().zip(embeddings) {
                match self
                    .intel
                    .upsert_chunk_embedding(chunk_id, model, hash, &vector)
                {
                    Ok(()) => report.indexed_chunks += 1,
                    Err(SaltError::InvalidInput(_)) => report.skipped_chunks += 1,
                    Err(_) => report.failed_chunks += 1,
                }
            }
        }
        to_ffi_json(&report)
    }

    // ------------------------------------------------------------------------
    // Zero-Backend Sync (WebDAV + LAN mDNS/QUIC)
    // ------------------------------------------------------------------------

    pub fn get_webdav_config_json(&self) -> Result<String, FfiError> {
        let cfg = self.vault.load_webdav_config()?;
        Ok(serde_json::to_string(&cfg).unwrap_or_else(|_| "{}".into()))
    }

    pub fn save_webdav_config_json(&self, config_json: String) -> Result<(), FfiError> {
        let cfg: WebDavConfig =
            serde_json::from_str(&config_json).map_err(|e| FfiError::InvalidInput {
                detail: e.to_string(),
            })?;
        self.vault.save_webdav_config(&cfg)?;
        Ok(())
    }

    pub fn sync_webdav_now_json(&self) -> Result<String, FfiError> {
        self.sync_webdav_with_policy_json(false)
    }

    pub fn sync_webdav_with_policy_json(&self, is_metered: bool) -> Result<String, FfiError> {
        let _sync_guard = self.webdav_sync_lock.lock();
        let cfg = self.vault.load_webdav_config()?;
        if !cfg.enabled {
            return Err(FfiError::InvalidInput {
                detail: "WebDAV sync is disabled in configuration".into(),
            });
        }
        let client =
            WebDavSyncClient::from_config(&cfg, self.secrets.as_ref(), BackoffSchedule::default())?;
        let policy = if is_metered {
            SyncNetworkPolicy::metered_guard()
        } else {
            SyncNetworkPolicy::default()
        };
        let report = GLOBAL_RUNTIME.block_on(client.sync_once_with_policy(&self.vault, policy))?;
        self.intel.rebuild_from_vault(&self.vault)?;
        self.spatial_cache.write().clear();
        Ok(serde_json::to_string(&report).unwrap_or_else(|_| "{}".into()))
    }

    pub fn get_sync_prefs_json(&self) -> Result<String, FfiError> {
        let prefs = self.vault.load_sync_prefs();
        Ok(serde_json::to_string(&prefs).unwrap_or_else(|_| "{}".into()))
    }

    pub fn save_sync_prefs_json(&self, prefs_json: String) -> Result<(), FfiError> {
        let prefs: LocalSyncPrefs =
            serde_json::from_str(&prefs_json).map_err(|e| FfiError::InvalidInput {
                detail: e.to_string(),
            })?;
        self.vault.save_sync_prefs(&prefs)?;
        Ok(())
    }

    pub fn list_paired_peers_json(&self) -> Result<String, FfiError> {
        let peers = self.vault.load_paired_peers();
        Ok(serde_json::to_string(&peers).unwrap_or_else(|_| "[]".into()))
    }

    pub fn remove_paired_peer(&self, device_id: String) -> Result<(), FfiError> {
        self.vault.remove_paired_peer(&device_id)?;
        Ok(())
    }

    pub fn set_paired_peer_auto_sync(
        &self,
        device_id: String,
        enabled: bool,
    ) -> Result<(), FfiError> {
        self.vault.set_paired_peer_auto_sync(&device_id, enabled)?;
        Ok(())
    }

    pub fn start_lan_p2p(&self, enable_mdns: bool) -> Result<String, FfiError> {
        let node = self.ensure_lan_p2p_node(enable_mdns)?;
        Ok(self.build_lan_node_info_json(&node))
    }

    pub fn stop_lan_p2p(&self) {
        if let Some(node) = self.p2p_node.lock().take() {
            node.shutdown();
        }
    }

    pub fn rotate_lan_pairing_info_json(&self) -> Result<String, FfiError> {
        let slot = self.p2p_node.lock();
        let node = slot.as_ref().ok_or_else(|| FfiError::InvalidInput {
            detail: "LAN P2P is not running".into(),
        })?;
        let _ = node.rotate_pairing_info();
        Ok(self.build_lan_node_info_json(node))
    }

    pub fn refresh_lan_network_json(&self) -> Result<String, FfiError> {
        let slot = self.p2p_node.lock();
        let node = slot.as_ref().ok_or_else(|| FfiError::InvalidInput {
            detail: "LAN P2P is not running".into(),
        })?;
        let _ = node.refresh_local_ip();
        Ok(self.build_lan_node_info_json(node))
    }

    pub fn list_lan_peers_json(&self) -> String {
        let slot = self.p2p_node.lock();
        match slot.as_ref() {
            Some(node) => {
                serde_json::to_string(&node.discovered_peers()).unwrap_or_else(|_| "[]".into())
            }
            None => "[]".into(),
        }
    }

    pub fn pair_with_lan_peer_json(
        &self,
        host: String,
        port: u16,
        expected_fingerprint: String,
        pairing_secret: String,
    ) -> Result<String, FfiError> {
        let addr: SocketAddr =
            format!("{host}:{port}")
                .parse()
                .map_err(|e: std::net::AddrParseError| FfiError::InvalidInput {
                    detail: e.to_string(),
                })?;

        let node = self.ensure_lan_p2p_node(true)?;
        GLOBAL_RUNTIME.block_on(node.pair_with_peer(
            addr,
            &expected_fingerprint,
            &pairing_secret,
            &self.vault,
        ))?;
        let res =
            GLOBAL_RUNTIME.block_on(node.sync_with_peer(addr, &expected_fingerprint, &self.vault))?;
        if res.received_packets > 0 {
            self.intel.rebuild_from_vault(&self.vault)?;
            self.spatial_cache.write().clear();
        }
        Ok(serde_json::to_string(&res).unwrap_or_else(|_| "{}".into()))
    }

    pub fn sync_with_lan_peer_json(
        &self,
        host: String,
        port: u16,
        expected_fingerprint: String,
    ) -> Result<String, FfiError> {
        let addr: SocketAddr =
            format!("{host}:{port}")
                .parse()
                .map_err(|e: std::net::AddrParseError| FfiError::InvalidInput {
                    detail: e.to_string(),
                })?;

        let node = self.ensure_lan_p2p_node(false)?;
        let res =
            GLOBAL_RUNTIME.block_on(node.sync_with_peer(addr, &expected_fingerprint, &self.vault))?;
        if res.received_packets > 0 {
            self.intel.rebuild_from_vault(&self.vault)?;
            self.spatial_cache.write().clear();
        }
        Ok(serde_json::to_string(&res).unwrap_or_else(|_| "{}".into()))
    }

    pub fn sync_all_paired_lan_peers_json(&self) -> Result<String, FfiError> {
        let node = self.ensure_lan_p2p_node(false)?;
        let report = GLOBAL_RUNTIME.block_on(node.sync_all_paired_peers(&self.vault, 3_000));
        if report.total_received_packets > 0 {
            self.intel.rebuild_from_vault(&self.vault)?;
            self.spatial_cache.write().clear();
        }
        Ok(serde_json::to_string(&report).unwrap_or_else(|_| "{}".into()))
    }

    pub fn redact_log_text(&self, raw: String) -> String {
        redact_sensitive_text(&raw)
    }
}

impl SaltEngine {
    fn reindex_page_in_intel(&self, page_id: &str) {
        let _ = self.intel.refresh_page_index(&self.vault, page_id);
    }

    fn ensure_embeddings_for_query(
        &self,
        cfg: &RouterConfig,
        query_text: &str,
        is_private_scope: bool,
    ) -> Option<(String, Vec<f32>)> {
        let provider_id = cfg.default_embedding_provider.trim();
        if provider_id.is_empty() || query_text.trim().is_empty() {
            return None;
        }
        let provider = cfg.providers.iter().find(|p| p.id == provider_id)?;
        SaltRouter::enforce_privacy_guard(is_private_scope, provider).ok()?;
        let model = embedding_model(cfg, provider);
        if model.is_empty() {
            return None;
        }
        let texts = [query_text.to_owned()];
        let vector = GLOBAL_RUNTIME.block_on(async {
            tokio::time::timeout(
                Duration::from_secs(5),
                self.router.embed_texts_with_privacy(
                    provider,
                    is_private_scope,
                    Some(model),
                    &texts,
                ),
            )
            .await
            .ok()?
            .ok()?
            .into_iter()
            .next()
        })?;
        Some((model.to_owned(), vector))
    }

    fn grounding_for_query(
        &self,
        cfg: &RouterConfig,
        query_text: &str,
        exclude_page_id: Option<&str>,
        is_private_scope: bool,
        provider: &ProviderConfig,
    ) -> Result<Vec<GroundingChunk>, FfiError> {
        if !cfg.vault_grounding_enabled {
            return Ok(Vec::new());
        }
        let provider_is_local = is_local_or_rfc1918_endpoint(&provider.base_url);
        let embedding = self.ensure_embeddings_for_query(cfg, query_text, is_private_scope);
        Ok(self.intel.query_grounding_chunks(
            query_text,
            exclude_page_id,
            provider_is_local,
            embedding
                .as_ref()
                .map(|(model, vector)| (model.as_str(), vector.as_slice())),
            3,
            1200,
        )?)
    }

    fn stream_initial_halo(
        &self,
        halo: HaloAnnotation,
        provider: ProviderConfig,
        req: HaloInferenceRequest,
        query_text: &str,
        callback: Box<dyn HaloStreamCallback>,
    ) -> Result<Arc<HaloCancelHandle>, FfiError> {
        let mut sink = FfiStreamBridge {
            callback,
            vault: Arc::clone(&self.vault),
            page_id: halo.page_id.clone(),
            halo_id: halo.halo_id.clone(),
            user_turn_content: None,
            allowed_citations: Vec::new(),
            hint_level: u8::from(req.preset.output_mode == HaloOutputMode::SocraticTutor),
            append_mode: false,
        };
        if req.preset.output_mode == HaloOutputMode::OcrMarkdown && halo.doc_id.is_none() {
            self.vault.upsert_halo(&halo)?;
            let token = CancellationToken::new();
            let stream_token = token.clone();
            let router = Arc::clone(&self.router);
            GLOBAL_RUNTIME.spawn(async move {
                let _ = router
                    .stream_halo(&provider, &req, stream_token, Arc::new(sink))
                    .await;
            });
            return Ok(Arc::new(HaloCancelHandle { token }));
        }

        let cfg = self.vault.load_router_config()?;
        let grounding_chunks = self.grounding_for_query(
            &cfg,
            query_text,
            Some(&halo.page_id),
            req.page_is_private,
            &provider,
        )?;
        let instruction = req
            .user_prompt_extra
            .as_deref()
            .unwrap_or("Apply this preset to the selected region.");
        let user_content = if req.context_markdown.trim().is_empty() {
            instruction.to_owned()
        } else {
            format!(
                "{instruction}\n\n### Note Context\n{}",
                req.context_markdown
            )
        };
        sink.user_turn_content = Some(user_content.clone());
        sink.allowed_citations = allowed_citations(&grounding_chunks);
        let chat = LearningChatRequest {
            is_private: req.page_is_private,
            system_prompt: req.preset.system_prompt,
            messages: vec![ChatMessagePayload {
                role: HaloTurnRole::User,
                text: user_content,
                image_webp: req.webp_slice,
            }],
            grounding_chunks,
            output_language: req.output_language,
            max_tokens: 2048,
        };
        self.vault.upsert_halo(&halo)?;
        Ok(self.spawn_learning_chat(provider, chat, Arc::new(sink)))
    }

    fn spawn_learning_chat(
        &self,
        provider: ProviderConfig,
        req: LearningChatRequest,
        sink: Arc<dyn StreamSink>,
    ) -> Arc<HaloCancelHandle> {
        let token = CancellationToken::new();
        let stream_token = token.clone();
        let router = Arc::clone(&self.router);
        GLOBAL_RUNTIME.spawn(async move {
            let _ = router
                .stream_chat(&provider, &req, stream_token, sink)
                .await;
        });
        Arc::new(HaloCancelHandle { token })
    }

    fn ensure_lan_p2p_node(&self, enable_discovery: bool) -> Result<Arc<LanP2pNode>, FfiError> {
        let _guard = GLOBAL_RUNTIME.enter();
        let mut slot = self.p2p_node.lock();
        if let Some(existing) = slot.as_ref() {
            if !enable_discovery || existing.is_discovery_enabled() {
                return Ok(Arc::clone(existing));
            }
            // Upgrade discovery-less background sync node so LAN mDNS/UDP discovery becomes active.
            if let Some(old) = slot.take() {
                old.shutdown();
            }
        }
        let hook = self.make_remote_sync_hook();
        let relay = self.make_salt_relay_handler();
        let node = Arc::new(LanP2pNode::start_with_relay(
            Arc::clone(&self.vault),
            enable_discovery,
            Some(hook),
            Some(relay),
        )?);
        *slot = Some(Arc::clone(&node));
        Ok(node)
    }

    fn build_lan_node_info_json(&self, node: &LanP2pNode) -> String {
        let p = node.pairing_info();
        let info = LanNodeInfoJson {
            device_id: self.vault.device_state().device_id,
            host_ip: node.local_ip(),
            port: node.local_port(),
            fingerprint: node.cert_fingerprint().to_string(),
            pairing_token: p.token,
            pairing_pin: p.pin,
            pairing_expires_at_utc: p.expires_at_utc,
        };
        serde_json::to_string(&info).unwrap_or_else(|_| "{}".into())
    }

    fn make_remote_sync_hook(&self) -> salt_sync::OnRemoteSyncHook {
        let vault = Arc::clone(&self.vault);
        let intel = Arc::clone(&self.intel);
        let spatial = Arc::clone(&self.spatial_cache);
        Arc::new(move |scope: RemoteSyncScope| {
            if scope.pages_changed {
                let _ = intel.rebuild_from_vault(&vault);
                spatial.write().clear();
            }
            if scope.inbox_changed {
                vault.bump_inbox_sync_revision();
            }
            vault.bump_sync_revision();
        })
    }

    fn make_salt_relay_handler(&self) -> SaltRelayHandler {
        let vault = Arc::clone(&self.vault);
        let router = Arc::clone(&self.router);
        Arc::new(move |req: RelayEnrichRequest| {
            let vault = Arc::clone(&vault);
            let router = Arc::clone(&router);
            Box::pin(async move {
                let cfg = vault.load_router_config()?;
                if !cfg.salt_relay_enabled {
                    return Err(SaltError::PrivacyBlocked {
                        endpoint: "salt_relay".into(),
                        reason: "SaltRelay is disabled in desktop settings".into(),
                    });
                }
                let local_provider = find_local_provider_for_kind(&cfg, req.kind)?;
                let whisper_provider = build_local_whisper_provider(&cfg);
                router
                    .enrich_inbox_item(
                        &local_provider,
                        whisper_provider.as_ref(),
                        &InboxEnrichmentRequest {
                            is_private: true,
                            kind: req.kind,
                            text_note: req.text_note,
                            media_bytes: req.media_bytes,
                            media_ext: req.media_ext,
                            output_language: req.output_language,
                        },
                    )
                    .await
            })
        })
    }

    fn ensure_spatial_index(&self, page_id: &str, canvas: &CanvasSnapshot) -> CanvasSpatialIndex {
        let key = (page_id.to_string(), canvas.canvas_id.clone());
        if let Some(existing) = self.spatial_cache.read().get(&key) {
            return existing.clone();
        }
        let built = CanvasSpatialIndex::build_from_snapshot(canvas);
        self.spatial_cache.write().insert(key, built.clone());
        built
    }

    fn resolve_provider(
        &self,
        override_id: Option<&str>,
        needs_vision: bool,
    ) -> Result<salt_types::ProviderConfig, FfiError> {
        let cfg = self.vault.load_router_config()?;
        let target_id = override_id
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| {
                if needs_vision {
                    cfg.default_vision_provider.as_str()
                } else {
                    cfg.default_text_provider.as_str()
                }
            });
        cfg.providers
            .into_iter()
            .find(|p| p.id == target_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: format!("AI provider '{target_id}' is not configured"),
            })
    }

    fn resolve_effective_output_language(&self, ui_hint: Option<&str>) -> Option<String> {
        let cfg = self.vault.load_router_config().ok();
        let ai_pref = cfg
            .as_ref()
            .map(|c| c.ai_output_language.trim())
            .unwrap_or("follow_ui");
        let chosen = if ai_pref.is_empty() || ai_pref.eq_ignore_ascii_case("follow_ui") {
            let ui_pref = cfg
                .as_ref()
                .map(|c| c.ui_language.trim())
                .unwrap_or("system");
            if ui_pref.is_empty() || ui_pref.eq_ignore_ascii_case("system") {
                ui_hint.unwrap_or("").trim().to_string()
            } else {
                ui_pref.to_string()
            }
        } else {
            ai_pref.to_string()
        };
        if chosen.is_empty() {
            None
        } else {
            Some(chosen)
        }
    }
}

fn halo_turn(role: HaloTurnRole, content: String) -> HaloTurn {
    HaloTurn {
        turn_id: new_ulid(),
        role,
        content,
        hint_level: 0,
        citations: Vec::new(),
        created_at_utc: now_utc_ms(),
    }
}

fn find_halo<'a>(snap: &'a PageSnapshot, halo_id: &str) -> Result<&'a HaloAnnotation, FfiError> {
    snap.halos
        .iter()
        .find(|halo| halo.halo_id == halo_id)
        .ok_or_else(|| FfiError::NotFound {
            detail: format!("Halo {halo_id} not found"),
        })
}

fn find_card<'a>(snap: &'a PageSnapshot, card_id: &str) -> Result<&'a FlashCard, FfiError> {
    snap.cards
        .iter()
        .find(|card| card.card_id == card_id && !card.archived)
        .ok_or_else(|| FfiError::NotFound {
            detail: format!("Flashcard {card_id} not found"),
        })
}

fn card_source_is_private(snap: &PageSnapshot, card: &FlashCard) -> bool {
    snap.meta.is_private
        || card.anchor_halo_id.as_deref().is_some_and(|halo_id| {
            snap.halos
                .iter()
                .any(|halo| halo.halo_id == halo_id && halo.source_is_private)
        })
}

fn card_context_excerpt(snap: &PageSnapshot, card: &FlashCard) -> String {
    let halo = card
        .anchor_halo_id
        .as_deref()
        .and_then(|id| find_halo(snap, id).ok());
    if let Some(halo) = halo {
        if !halo.context_excerpt.trim().is_empty() {
            return halo.context_excerpt.clone();
        }
        let body = halo
            .doc_id
            .as_deref()
            .and_then(|id| snap.documents.iter().find(|doc| doc.doc_id == id))
            .map_or(snap.body_markdown.as_str(), |doc| {
                doc.body_markdown.as_str()
            });
        return extract_markdown_context(
            body,
            halo.anchor_text_offset.map(|offset| offset as usize),
        );
    }
    snap.body_markdown.trim().chars().take(240).collect()
}

fn allowed_citations(chunks: &[GroundingChunk]) -> Vec<HaloCitation> {
    chunks
        .iter()
        .map(|chunk| HaloCitation {
            page_id: chunk.page_id.clone(),
            title: chunk.title.clone(),
            heading: chunk.heading.clone(),
            excerpt: chunk.excerpt.clone(),
        })
        .collect()
}

fn embedding_model<'a>(cfg: &'a RouterConfig, provider: &'a ProviderConfig) -> &'a str {
    let model = cfg.embedding_model.trim();
    if model.is_empty() {
        provider.model.trim()
    } else {
        model
    }
}

fn to_ffi_json<T: Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(|err| FfiError::Internal {
        detail: err.to_string(),
    })
}

fn normalize_tag(tag: &str) -> String {
    tag.trim().trim_start_matches('#').to_lowercase()
}

fn no_briefing_cards() -> FfiError {
    FfiError::NotFound {
        detail: "No struggling cards or review data found for this scope".into(),
    }
}

fn pick_non_overlapping_pin(
    bbox: RectF,
    existing_halos: &[HaloAnnotation],
    canvas_id: &str,
) -> (f32, f32) {
    let mut px = bbox.max_x;
    let mut py = bbox.min_y;
    let existing_pins: Vec<(f32, f32)> = existing_halos
        .iter()
        .filter(|h| h.canvas_id.as_deref() == Some(canvas_id))
        .filter_map(|h| {
            let x = h.pin_x.or_else(|| h.anchor_bbox.map(|b| b.max_x))?;
            let y = h.pin_y.or_else(|| h.anchor_bbox.map(|b| b.min_y))?;
            Some((x, y))
        })
        .collect();

    for _ in 0..12 {
        let collides = existing_pins
            .iter()
            .any(|&(ex, ey)| (ex - px).hypot(ey - py) < 26.0);
        if !collides {
            break;
        }
        py += 34.0;
        if py > bbox.max_y + 120.0 {
            py = bbox.min_y;
            px += 34.0;
        }
    }
    (px, py)
}

fn parse_page_mode(raw: &str) -> PageMode {
    match raw.to_ascii_lowercase().as_str() {
        "journal" => PageMode::Journal,
        _ => PageMode::Study,
    }
}

fn parse_brush_kind(raw: &str) -> BrushKind {
    match raw.to_ascii_lowercase().as_str() {
        "highlighter" => BrushKind::Highlighter,
        "eraser" => BrushKind::Eraser,
        "halo_amber" => BrushKind::HaloAmber,
        "halo_glacier" => BrushKind::HaloGlacier,
        "halo_mineral" => BrushKind::HaloMineral,
        "halo_emerald" => BrushKind::HaloEmerald,
        _ => BrushKind::Pen,
    }
}

fn stroke_hits_circle(points_xyp: &[f32], cx: f32, cy: f32, radius: f32) -> bool {
    let n = points_xyp.len() / 3;
    if n == 0 {
        return false;
    }
    let r2 = radius * radius;
    if n == 1 {
        let dx = points_xyp[0] - cx;
        let dy = points_xyp[1] - cy;
        return dx * dx + dy * dy <= r2;
    }
    for i in 0..(n - 1) {
        let x0 = points_xyp[i * 3];
        let y0 = points_xyp[i * 3 + 1];
        let x1 = points_xyp[(i + 1) * 3];
        let y1 = points_xyp[(i + 1) * 3 + 1];
        let vx = x1 - x0;
        let vy = y1 - y0;
        let len2 = vx * vx + vy * vy;
        let t = if len2 > 1e-6 {
            (((cx - x0) * vx + (cy - y0) * vy) / len2).clamp(0.0, 1.0)
        } else {
            0.0
        };
        let px = x0 + t * vx;
        let py = y0 + t * vy;
        let dx = cx - px;
        let dy = cy - py;
        if dx * dx + dy * dy <= r2 {
            return true;
        }
    }
    false
}

fn find_local_provider_for_kind(
    cfg: &RouterConfig,
    kind: salt_types::InboxKind,
) -> SaltResult<ProviderConfig> {
    let preferred_id = match kind {
        salt_types::InboxKind::PhotoNote => cfg.default_vision_provider.as_str(),
        salt_types::InboxKind::VoiceMemo => cfg.default_audio_provider.as_str(),
        _ => cfg.default_text_provider.as_str(),
    };
    if let Some(p) = cfg.providers.iter().find(|p| p.id == preferred_id) {
        if is_local_or_rfc1918_endpoint(&p.base_url) {
            return Ok(p.clone());
        }
    }
    if let Some(local) = cfg
        .providers
        .iter()
        .find(|p| is_local_or_rfc1918_endpoint(&p.base_url))
    {
        return Ok(local.clone());
    }
    Err(SaltError::PrivacyBlocked {
        endpoint: preferred_id.into(),
        reason: "No local/RFC1918 Ollama provider available for #private SaltRelay".into(),
    })
}

fn build_local_whisper_provider(cfg: &RouterConfig) -> Option<ProviderConfig> {
    let url = cfg.local_whisper_url.trim();
    if url.is_empty() || !is_local_or_rfc1918_endpoint(url) {
        return None;
    }
    Some(ProviderConfig {
        id: "whisper-local".into(),
        name: "Local Whisper".into(),
        kind: AiProviderKind::OpenAiCompatible,
        base_url: url.to_string(),
        model: "whisper-1".into(),
        api_key_ref: String::new(),
    })
}

async fn enrich_inbox_item_impl(
    vault: Arc<VaultStore>,
    router: Arc<SaltRouter>,
    p2p_slot: Arc<Mutex<Option<Arc<LanP2pNode>>>>,
    inbox_id: String,
) -> Result<InboxItemView, FfiError> {
    let item = vault.get_inbox_item(&inbox_id)?;
    let cfg = vault.load_router_config()?;

    let (media_rel, media_ext) = match item.kind {
        salt_types::InboxKind::VoiceMemo => (
            item.payload.audio_asset_rel_path.clone(),
            item.payload
                .audio_asset_rel_path
                .as_deref()
                .and_then(|p| p.rsplit('.').next())
                .map(str::to_string)
                .or_else(|| Some("ogg".into())),
        ),
        salt_types::InboxKind::PhotoNote => (
            item.payload.image_asset_rel_path.clone(),
            Some("webp".into()),
        ),
        _ => (None, None),
    };
    let media_bytes = match media_rel {
        Some(rel) => {
            let safe_path = vault.asset_abs_path_checked(&rel)?;
            Some(
                std::fs::read(safe_path)
                    .map_err(|e| FfiError::Internal { detail: e.to_string() })?,
            )
        }
        None => None,
    };

    let output_language = {
        let ai_pref = cfg.ai_output_language.trim();
        if ai_pref.is_empty() || ai_pref.eq_ignore_ascii_case("follow_ui") {
            let ui_pref = cfg.ui_language.trim();
            if ui_pref.is_empty() || ui_pref.eq_ignore_ascii_case("system") {
                None
            } else {
                Some(ui_pref.to_string())
            }
        } else {
            Some(ai_pref.to_string())
        }
    };

    if item.is_private {
        // 1. Try direct local RFC1918 endpoint if running on PC or configured to LAN Ollama + Whisper
        let local_provider_opt = find_local_provider_for_kind(&cfg, item.kind).ok();
        let local_whisper_opt = build_local_whisper_provider(&cfg);
        let can_run_direct_local = match item.kind {
            salt_types::InboxKind::VoiceMemo => {
                local_whisper_opt.is_some()
                    || local_provider_opt
                        .as_ref()
                        .map(|p| p.kind != AiProviderKind::OllamaLocal)
                        .unwrap_or(false)
            }
            _ => local_provider_opt.is_some(),
        };

        if can_run_direct_local {
            if let Some(local_p) = local_provider_opt {
                let _ = vault.update_inbox_enrichment(
                    &inbox_id,
                    TranscriptStatus::Processing,
                    None,
                    None,
                    None,
                );
                match router
                    .enrich_inbox_item(
                        &local_p,
                        local_whisper_opt.as_ref(),
                        &InboxEnrichmentRequest {
                            is_private: true,
                            kind: item.kind,
                            text_note: item.payload.text_note.clone(),
                            media_bytes: media_bytes.clone(),
                            media_ext: media_ext.clone(),
                            output_language: output_language.clone(),
                        },
                    )
                    .await
                {
                    Ok(out) => {
                        let updated = vault.update_inbox_enrichment(
                            &inbox_id,
                            TranscriptStatus::Completed,
                            out.transcript_text,
                            out.summary_text,
                            Some(out.auto_tags),
                        )?;
                        return Ok(updated.into());
                    }
                    Err(_) => {
                        // Fall through to LAN relay peer if local endpoint isn't reachable directly
                    }
                }
            }
        }

        // 2. Try paired/discovered LAN SaltRelay peer over pinned QUIC
        let node_opt = p2p_slot.lock().clone();
        if let Some(node) = node_opt {
            if let Some(relay_peer) = node
                .discovered_peers()
                .into_iter()
                .find(|p| p.relay_available && p.is_paired)
            {
                if let Ok(addr) = format!("{}:{}", relay_peer.host, relay_peer.port).parse::<SocketAddr>() {
                    let _ = vault.update_inbox_enrichment(
                        &inbox_id,
                        TranscriptStatus::Processing,
                        None,
                        None,
                        None,
                    );
                    if let Ok(out) = node
                        .relay_enrich_with_peer(
                            addr,
                            &relay_peer.cert_fingerprint,
                            RelayEnrichRequest {
                                relay_request_id: new_ulid(),
                                kind: item.kind,
                                is_private: true,
                                text_note: item.payload.text_note.clone(),
                                media_bytes,
                                media_ext,
                                output_language,
                            },
                        )
                        .await
                    {
                        let updated = vault.update_inbox_enrichment(
                            &inbox_id,
                            TranscriptStatus::Completed,
                            out.transcript_text,
                            out.summary_text,
                            Some(out.auto_tags),
                        )?;
                        return Ok(updated.into());
                    }
                }
            }
        }

        // 3. Privacy-first fallback: NEVER touch cloud API; keep waiting for LAN SaltRelay
        let waiting = vault.update_inbox_enrichment(
            &inbox_id,
            TranscriptStatus::WaitingForLanRelay,
            None,
            None,
            None,
        )?;
        return Ok(waiting.into());
    }

    // Non-private item: route through configured audio/vision/text BYOK provider
    let target_id = match item.kind {
        salt_types::InboxKind::VoiceMemo => cfg.default_audio_provider.as_str(),
        salt_types::InboxKind::PhotoNote => cfg.default_vision_provider.as_str(),
        _ => cfg.default_text_provider.as_str(),
    };
    let provider = cfg
        .providers
        .iter()
        .find(|p| p.id == target_id)
        .or_else(|| cfg.providers.iter().find(|p| p.id == cfg.default_text_provider))
        .cloned()
        .ok_or_else(|| FfiError::NotFound {
            detail: format!("AI provider '{target_id}' is not configured"),
        })?;
    let whisper_opt = build_local_whisper_provider(&cfg);

    let _ = vault.update_inbox_enrichment(
        &inbox_id,
        TranscriptStatus::Processing,
        None,
        None,
        None,
    );
    match router
        .enrich_inbox_item(
            &provider,
            whisper_opt.as_ref(),
            &InboxEnrichmentRequest {
                is_private: false,
                kind: item.kind,
                text_note: item.payload.text_note,
                media_bytes,
                media_ext,
                output_language,
            },
        )
        .await
    {
        Ok(out) => {
            let updated = vault.update_inbox_enrichment(
                &inbox_id,
                TranscriptStatus::Completed,
                out.transcript_text,
                out.summary_text,
                Some(out.auto_tags),
            )?;
            Ok(updated.into())
        }
        Err(e) => {
            let _ = vault.update_inbox_enrichment(
                &inbox_id,
                TranscriptStatus::Failed,
                None,
                None,
                None,
            );
            Err(e.into())
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{encode_raw_points_le, RawStrokePoint};
    use std::io::{BufRead, BufReader, Read, Write};
    use std::net::{TcpListener, TcpStream};

    fn read_loopback_request(stream: &mut TcpStream) -> serde_json::Value {
        stream
            .set_read_timeout(Some(Duration::from_secs(5)))
            .unwrap();
        let mut reader = BufReader::new(stream);
        let mut content_length = None;
        loop {
            let mut line = String::new();
            assert_ne!(reader.read_line(&mut line).unwrap(), 0);
            if line == "\r\n" {
                break;
            }
            if let Some((name, value)) = line.split_once(':') {
                if name.eq_ignore_ascii_case("content-length") {
                    content_length = Some(value.trim().parse::<usize>().unwrap());
                }
            }
        }
        let mut body = vec![0; content_length.unwrap()];
        reader.read_exact(&mut body).unwrap();
        serde_json::from_slice(&body).unwrap()
    }

    struct TestSecrets;
    impl PlatformSecretStore for TestSecrets {
        fn get_secret(&self, key_ref: String) -> Result<String, FfiError> {
            Ok(format!("test-secret-{key_ref}"))
        }
    }

    #[test]
    fn ffi_model_discovery_uses_draft_key_and_leaves_vault_untouched() {
        struct SecretsWithReadCount(Arc<std::sync::atomic::AtomicUsize>);
        impl PlatformSecretStore for SecretsWithReadCount {
            fn get_secret(&self, _: String) -> Result<String, FfiError> {
                self.0.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
                Ok("existing-stored-key".into())
            }
        }

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let vault = std::env::temp_dir().join(format!("saltnote_ffi_discovery_{}", new_ulid()));
        let reads = Arc::new(std::sync::atomic::AtomicUsize::new(0));
        let engine = SaltEngine::open(
            vault.display().to_string(),
            "Discovery test".into(),
            Box::new(SecretsWithReadCount(Arc::clone(&reads))),
        )
        .unwrap();
        let router_path = engine.vault.paths().router_config_path();
        let before = std::fs::read(&router_path).unwrap();
        let modified_before = std::fs::metadata(&router_path).unwrap().modified().unwrap();

        let base_url = format!("http://{}/gateway/v1", listener.local_addr().unwrap());
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            stream
                .set_read_timeout(Some(Duration::from_secs(5)))
                .unwrap();
            let mut reader = BufReader::new(&mut stream);
            let mut headers = String::new();
            loop {
                let mut line = String::new();
                assert_ne!(reader.read_line(&mut line).unwrap(), 0);
                if line == "\r\n" {
                    break;
                }
                headers.push_str(&line);
            }
            assert!(headers.starts_with("GET /gateway/v1/models HTTP/1.1\r\n"));
            assert!(headers.contains("authorization: Bearer ffi-key-draft\r\n"));
            let body =
                r#"{"data":[{"id":"catalog-model","owned_by":"gateway","capabilities":["text"]}]}"#;
            write!(
                stream,
                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                body.len(),
            ).unwrap();
        });

        let models_json = engine
            .discover_provider_models_json(
                "open_ai_compatible".into(),
                base_url,
                "vault://existing".into(),
                Some("ffi-key-draft".into()),
            )
            .unwrap();
        server.join().unwrap();
        assert_eq!(
            serde_json::from_str::<serde_json::Value>(&models_json).unwrap(),
            json!({
                "models": [{"id": "catalog-model", "owned_by": "gateway", "capabilities": ["text"]}],
                "truncated": false
            })
        );
        assert_eq!(std::fs::read(&router_path).unwrap(), before);
        assert_eq!(
            std::fs::metadata(&router_path).unwrap().modified().unwrap(),
            modified_before
        );
        assert_eq!(reads.load(std::sync::atomic::Ordering::SeqCst), 0);
        drop(engine);
        let _ = std::fs::remove_dir_all(vault);
    }

    #[test]
    fn ffi_model_discovery_rejects_unknown_provider_kinds() {
        let vault =
            std::env::temp_dir().join(format!("saltnote_ffi_discovery_kind_{}", new_ulid()));
        let engine = SaltEngine::open(
            vault.display().to_string(),
            "Discovery test".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        assert!(matches!(
            engine.discover_provider_models_json("unknown".into(), String::new(), String::new(), None),
            Err(FfiError::InvalidInput { detail }) if detail.contains("provider kind")
        ));
        drop(engine);
        let _ = std::fs::remove_dir_all(vault);
    }

    struct TestStream(std::sync::mpsc::Sender<Result<HaloAnnotation, String>>);

    impl HaloStreamCallback for TestStream {
        fn on_delta(&self, _chunk: String) {}

        fn on_complete(&self, markdown: String, halo_json: String) {
            let halo: HaloAnnotation = serde_json::from_str(&halo_json).unwrap();
            assert_eq!(halo.response_markdown, markdown);
            let _ = self.0.send(Ok(halo));
        }

        fn on_error(&self, code: String, message: String) {
            let _ = self.0.send(Err(format!("{code} {message}")));
        }
    }

    fn learning_page(engine: &SaltEngine, title: &str, body: &str, private: bool) -> String {
        let page: salt_types::PageMeta = serde_json::from_str(
            &engine
                .create_page(
                    title.into(),
                    "study".into(),
                    private,
                    r#"["math"]"#.into(),
                    body.into(),
                )
                .unwrap(),
        )
        .unwrap();
        page.page_id
    }

    fn legacy_learning_halo(page_id: &str) -> HaloAnnotation {
        HaloAnnotation {
            halo_id: new_ulid(),
            page_id: page_id.into(),
            canvas_id: None,
            doc_id: Some(MAIN_DOC_ID.into()),
            preset_id: "builtin.emerald_tutor".into(),
            anchor_bbox: None,
            anchor_text_offset: Some(0),
            pin_x: None,
            pin_y: None,
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: "Eigenvalue derivation".into(),
            response_markdown: "Start with the characteristic polynomial.".into(),
            source_is_private: false,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        }
    }

    #[test]
    fn ffi_learning_tools_work_offline() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_learning_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().into_owned(),
            "Learning".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        assert!(engine
            .get_halo_presets_json()
            .unwrap()
            .contains("builtin.emerald_tutor"));
        assert_eq!(parse_brush_kind("halo_emerald"), BrushKind::HaloEmerald);

        let page = learning_page(&engine, "Linear Algebra", "# Eigenvalue derivation", false);
        let related = learning_page(&engine, "Matrix Notes", "", false);
        engine
            .create_page_document(
                related.clone(),
                Some("Spectral theorem".into()),
                "Orthogonal diagonalization".into(),
            )
            .unwrap();
        let notes = engine.get_related_notes_json(page.clone(), 3).unwrap();
        let notes: Vec<salt_types::RelatedNoteSpark> = serde_json::from_str(&notes).unwrap();
        assert_eq!(notes[0].page_id, related);
        assert_eq!(notes[0].shared_tags, ["math"]);

        let inbox_id = engine
            .inbox()
            .capture_item(InboxCaptureInput {
                kind: InboxKind::QuickText,
                text_note: Some("Orthogonal diagonalization".into()),
                primary_media_bytes: None,
                primary_media_ext: None,
                thumb_webp_bytes: None,
                audio_duration_ms: 0,
                is_private: true,
            })
            .unwrap();
        let suggestion: salt_types::InboxPageSuggestion =
            serde_json::from_str(&engine.suggest_inbox_target_page_json(inbox_id).unwrap())
                .unwrap();
        assert_eq!(suggestion.page_id, related);
        let private = learning_page(
            &engine,
            "Private Math",
            "# Orthogonal diagonalization",
            true,
        );
        let cfg = engine.vault.load_router_config().unwrap();
        let cloud = engine.resolve_provider(Some("openai-byok"), false).unwrap();
        let chunks = engine
            .grounding_for_query(&cfg, "diagonalization", None, false, &cloud)
            .unwrap();
        assert!(chunks
            .iter()
            .any(|chunk| chunk.page_id == related && chunk.doc_id != MAIN_DOC_ID));
        assert!(chunks
            .iter()
            .all(|chunk| chunk.page_id != private && !chunk.is_private));

        let old: FlashCard = serde_json::from_str(
            &engine
                .create_enriched_flashcard(
                    page.clone(),
                    None,
                    "What is an eigenvalue?".into(),
                    "A scaling factor.".into(),
                    " ".into(),
                    Some("Think of scaling.".into()),
                    None,
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(old.card_kind, "standard");
        assert_eq!(
            engine
                .request_card_hint_json(
                    page.clone(),
                    old.card_id.clone(),
                    false,
                    Some("missing".into()),
                    None
                )
                .unwrap(),
            json!({"hint_text": "Think of scaling.", "cached": true}).to_string(),
        );
        let drafts =
            r#"[{"front":"What does multiplying by A do to an eigenvector?","back":"Scales it."}]"#;
        let splits: Vec<FlashCard> = serde_json::from_str(
            &engine
                .apply_leech_split_json(
                    page.clone(),
                    old.card_id.clone(),
                    drafts.into(),
                    Some("Focus on a single transformation.".into()),
                )
                .unwrap(),
        )
        .unwrap();
        assert_eq!(splits[0].card_kind, "atomic_split");
        assert_eq!(
            splits[0].misconception_note.as_deref(),
            Some("Focus on a single transformation.")
        );
        assert!(!engine.list_all_cards_json().unwrap().contains(&old.card_id));

        engine
            .create_flashcard(related, None, "Related card".into(), "Other answer".into())
            .unwrap();
        let insights: salt_types::LearningInsightsSummary =
            serde_json::from_str(&engine.get_learning_insights_json().unwrap()).unwrap();
        assert_eq!((insights.total_cards, insights.due_count), (2, 2));
        assert_eq!(insights.weakest_tags[0].key, "math");
        let plan = GLOBAL_RUNTIME
            .block_on(engine.intel().build_focused_micro_review_session(
                300,
                2,
                true,
                Some(page),
                Some("#MATH".into()),
            ))
            .unwrap();
        assert_eq!(plan.total_due_count, 1);
        assert_eq!(plan.cards[0].card_id, splits[0].card_id);
        assert!(matches!(
            engine.sync_vault_embeddings_json(None),
            Err(FfiError::InvalidInput { .. })
        ));
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn ffi_learning_cloud_calls_block_private_sources_before_streaming() {
        let tmp =
            std::env::temp_dir().join(format!("saltnote_ffi_learning_privacy_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().into_owned(),
            "Learning Privacy".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        let page = learning_page(&engine, "Private Math", "# Private derivation", true);
        let halo = legacy_learning_halo(&page);
        engine.vault.upsert_halo(&halo).unwrap();
        let card: FlashCard = serde_json::from_str(
            &engine
                .create_flashcard(
                    page.clone(),
                    Some(halo.halo_id.clone()),
                    "Private question".into(),
                    "Private answer".into(),
                )
                .unwrap(),
        )
        .unwrap();
        let cloud = || Some("openai-byok".into());
        let (tx, rx) = std::sync::mpsc::channel();
        let callback = || Box::new(TestStream(tx.clone()));
        assert!(matches!(
            engine.evaluate_feynman_answer_json(
                page.clone(),
                card.card_id.clone(),
                "Private explanation".into(),
                cloud(),
                None
            ),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.reply_halo_thread(
                page.clone(),
                halo.halo_id.clone(),
                String::new(),
                Some("next_hint".into()),
                cloud(),
                None,
                callback()
            ),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.crystallize_halo_misconception_cards_json(
                page.clone(),
                halo.halo_id,
                cloud(),
                None
            ),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.request_card_hint_json(page.clone(), card.card_id.clone(), true, cloud(), None),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.generate_transfer_quiz_json(page.clone(), card.card_id.clone(), cloud(), None),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.propose_leech_remediation_json(
                page.clone(),
                card.card_id.clone(),
                cloud(),
                None
            ),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.stream_weakness_briefing("page".into(), page.clone(), cloud(), None, callback()),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        assert!(matches!(
            engine.stream_weakness_briefing(
                "global".into(),
                String::new(),
                cloud(),
                None,
                callback()
            ),
            Err(FfiError::NotFound { .. })
        ));
        engine
            .submit_card_review(page, card.card_id, 1, 1000)
            .unwrap();
        for (scope, key) in [("tag", "#MATH"), ("global", "")] {
            assert!(matches!(
                engine.stream_weakness_briefing(
                    scope.into(),
                    key.into(),
                    cloud(),
                    None,
                    callback()
                ),
                Err(FfiError::PrivacyBlocked { .. })
            ));
        }
        assert!(rx.try_recv().is_err());
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn document_text_halo_sends_only_selection_or_uses_context_at_the_anchor() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_doc_halo_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().into_owned(),
            "Document Halo".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        let page_id = learning_page(&engine, "Course notes", "Unrelated primary document", false);
        let selected = "  Selected théorem.  ";
        let prefix = "# Nearby heading\n\nPreceding paragraph.\n\n";
        let body = format!(
            "{prefix}{selected}\n\nFollowing paragraph.\n\n{}Distant paragraph.",
            "x".repeat(420)
        );
        let doc = engine
            .vault
            .create_page_document(&page_id, Some("Chapter".into()), &body)
            .unwrap();
        let fallback_excerpt = format!("尾{}", "x".repeat(319));
        let blank_window_body = format!("{}{fallback_excerpt}", " ".repeat(420));
        let blank_window_doc = engine
            .vault
            .create_page_document(&page_id, None, &blank_window_body)
            .unwrap();

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let provider_id = "doc-halo-loopback";
        let mut cfg = engine.vault.load_router_config().unwrap();
        cfg.providers.push(ProviderConfig {
            id: provider_id.into(),
            name: "Document Halo loopback".into(),
            kind: AiProviderKind::OpenAiCompatible,
            base_url: format!("http://{}/v1", listener.local_addr().unwrap()),
            model: "test-model".into(),
            api_key_ref: String::new(),
        });
        engine
            .save_router_config_json(to_ffi_json(&cfg).unwrap())
            .unwrap();
        let (request_tx, request_rx) = std::sync::mpsc::channel();
        let server = std::thread::spawn(move || {
            for stream in listener.incoming().take(4) {
                let mut stream = stream.unwrap();
                request_tx.send(read_loopback_request(&mut stream)).unwrap();
                let reply = "data: {\"choices\":[{\"delta\":{\"content\":\"Reply.\"}}]}\n\ndata: [DONE]\n\n";
                write!(
                    stream,
                    "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{reply}",
                    reply.len(),
                ).unwrap();
            }
        });
        let trigger = |doc_id: &str, preset: &str, anchor_offset: u32, selection: &str| {
            let (tx, rx) = std::sync::mpsc::channel();
            let _handle = engine
                .trigger_text_halo_in_doc(
                    page_id.clone(),
                    doc_id.into(),
                    preset.into(),
                    anchor_offset,
                    selection.into(),
                    Some(provider_id.into()),
                    None,
                    Box::new(TestStream(tx)),
                )
                .unwrap();
            let halo = rx.recv_timeout(Duration::from_secs(5)).unwrap().unwrap();
            let request = request_rx.recv_timeout(Duration::from_secs(5)).unwrap();
            let user_content = request["messages"]
                .as_array()
                .unwrap()
                .iter()
                .find(|msg| msg["role"] == "user")
                .unwrap()["content"]
                .as_str()
                .unwrap()
                .to_owned();
            (halo, user_content, request)
        };

        let anchor = prefix.chars().count() as u32;
        for preset in ["builtin.amber_expand", "builtin.mineral_ocr"] {
            let (halo, content, request) = trigger(&doc.doc_id, preset, anchor, selected);
            assert_eq!(content, selected);
            assert_eq!(halo.context_excerpt, selected);
            let request = request.to_string();
            for unsent in [
                "Nearby heading",
                "Preceding paragraph.",
                "Following paragraph.",
                "### Note Context",
            ] {
                assert!(!request.contains(unsent));
            }
        }
        let (halo, content, _) = trigger(&doc.doc_id, "builtin.amber_expand", anchor, "");
        for nearby in [
            "# Nearby heading",
            "Preceding paragraph.",
            "Following paragraph.",
        ] {
            assert!(content.contains(nearby));
            assert!(halo.context_excerpt.contains(nearby));
        }
        assert!(content.contains("### Note Context"));
        assert!(!content.contains("Distant paragraph."));
        assert!(!content.contains("Unrelated primary document"));

        let (halo, content, _) = trigger(&blank_window_doc.doc_id, "builtin.amber_expand", 0, "  ");
        assert_eq!(halo.context_excerpt, fallback_excerpt);
        assert!(content.ends_with(&fallback_excerpt));
        server.join().unwrap();
        drop(engine);
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn private_inbox_halo_on_public_page_blocks_cloud_followups() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_inbox_privacy_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().into_owned(),
            "Inbox Privacy".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        let page = learning_page(&engine, "Public Math", "# Public notes", false);
        let inbox_id = engine.inbox().capture_item(InboxCaptureInput {
            kind: InboxKind::QuickText,
            text_note: Some("Private derivation".into()),
            primary_media_bytes: None,
            primary_media_ext: None,
            thumb_webp_bytes: None,
            audio_duration_ms: 0,
            is_private: true,
        }).unwrap();

        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let mut config = engine.vault.load_router_config().unwrap();
        config.vault_grounding_enabled = false;
        config.providers.push(ProviderConfig {
            id: "inbox-local-test".into(),
            name: "Inbox local test".into(),
            kind: AiProviderKind::OpenAiCompatible,
            base_url: format!("http://{}/v1", server.local_addr().unwrap()),
            model: "test-model".into(),
            api_key_ref: String::new(),
        });
        engine.save_router_config_json(to_ffi_json(&config).unwrap()).unwrap();
        let responder = std::thread::spawn(move || {
            let (mut stream, _) = server.accept().unwrap();
            read_loopback_request(&mut stream);
            let body = r#"{"choices":[{"message":{"content":"Try the determinant."}}]}"#;
            write!(stream, "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{body}", body.len()).unwrap();
        });
        let (tx, rx) = std::sync::mpsc::channel();
        let _initial = engine.trigger_inbox_halo(
            inbox_id,
            page.clone(),
            "builtin.emerald_tutor".into(),
            Some("inbox-local-test".into()),
            None,
            Box::new(TestStream(tx.clone())),
        ).unwrap();
        let halo = rx.recv_timeout(Duration::from_secs(5)).unwrap().unwrap();
        responder.join().unwrap();
        let snapshot = engine.vault.get_page_snapshot(&page).unwrap();
        assert!(!snapshot.meta.is_private);
        assert!(find_halo(&snapshot, &halo.halo_id).unwrap().source_is_private);

        assert!(matches!(engine.reply_halo_thread(
            page.clone(), halo.halo_id.clone(), String::new(), Some("next_hint".into()),
            Some("openai-byok".into()), None, Box::new(TestStream(tx)),
        ), Err(FfiError::PrivacyBlocked { .. })));
        assert!(matches!(engine.crystallize_halo_misconception_cards_json(
            page.clone(), halo.halo_id.clone(), Some("openai-byok".into()), None,
        ), Err(FfiError::PrivacyBlocked { .. })));
        let card: FlashCard = serde_json::from_str(
            &engine
                .create_enriched_flashcard(
                    page.clone(),
                    Some(halo.halo_id),
                    "What is the private derivation?".into(),
                    "Use the determinant.".into(),
                    "misconception".into(),
                    None,
                    None,
                )
                .unwrap(),
        )
        .unwrap();
        assert!(matches!(
            engine.request_card_hint_json(
                page,
                card.card_id,
                false,
                Some("openai-byok".into()),
                None,
            ),
            Err(FfiError::PrivacyBlocked { .. })
        ));
        drop(engine);
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn ffi_legacy_reply_and_briefing_keep_fts_citations_when_embeddings_fail() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_learning_stream_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().into_owned(),
            "Learning Stream".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        let page = learning_page(&engine, "Linear Algebra", "# Eigenvalue derivation", false);
        let source = learning_page(
            &engine,
            "Matrix Notes",
            "# Eigenvalue derivation\nUse the determinant.",
            false,
        );
        let halo = legacy_learning_halo(&page);
        engine.vault.upsert_halo(&halo).unwrap();
        let card: FlashCard = serde_json::from_str(
            &engine
                .create_flashcard(
                    page.clone(),
                    Some(halo.halo_id.clone()),
                    "Eigenvalue derivation?".into(),
                    "Use the determinant.".into(),
                )
                .unwrap(),
        )
        .unwrap();
        engine
            .submit_card_review(page.clone(), card.card_id, 1, 1000)
            .unwrap();

        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let provider = ProviderConfig {
            id: "test-loopback".into(),
            name: "Test loopback".into(),
            kind: AiProviderKind::OpenAiCompatible,
            base_url: format!("http://{}/v1", listener.local_addr().unwrap()),
            model: "test-model".into(),
            api_key_ref: String::new(),
        };
        let mut cfg = engine.vault.load_router_config().unwrap();
        cfg.default_embedding_provider = provider.id.clone();
        cfg.embedding_model = "test-embedding-model".into();
        cfg.providers.push(provider.clone());
        engine
            .save_router_config_json(to_ffi_json(&cfg).unwrap())
            .unwrap();

        let reply = format!("Try the determinant. [[{source}|Wrong title]] [[invented|Unknown]]");
        let sse = format!(
            "data: {}\n\ndata: [DONE]\n\n",
            json!({
                "choices": [{ "delta": { "content": reply } }],
            })
        );
        let (request_tx, request_rx) = std::sync::mpsc::channel();
        std::thread::spawn(move || {
            for (index, stream) in listener.incoming().take(5).enumerate() {
                let mut stream = stream.unwrap();
                let request = read_loopback_request(&mut stream);
                let (status, content_type, response) = match index {
                    0 | 2 => (
                        "503 Service Unavailable",
                        "text/plain",
                        "Embedding server offline".to_owned(),
                    ),
                    4 => {
                        let input = request["input"].as_array().unwrap();
                        let data: Vec<_> = input
                            .iter()
                            .enumerate()
                            .map(|(index, _)| json!({"index": index, "embedding": [1.0, 0.0]}))
                            .collect();
                        (
                            "200 OK",
                            "application/json",
                            json!({"data": data}).to_string(),
                        )
                    }
                    _ => ("200 OK", "text/event-stream", sse.clone()),
                };
                request_tx.send(request).unwrap();
                write!(
                    stream,
                    "HTTP/1.1 {status}\r\nContent-Type: {content_type}\r\nConnection: close\r\nContent-Length: {}\r\n\r\n{response}",
                    response.len(),
                ).unwrap();
            }
        });

        let (tx, rx) = std::sync::mpsc::channel();
        let _reply_handle = engine
            .reply_halo_thread(
                page.clone(),
                halo.halo_id.clone(),
                String::new(),
                Some("next_hint".into()),
                Some(provider.id.clone()),
                None,
                Box::new(TestStream(tx.clone())),
            )
            .unwrap();
        let updated = rx.recv_timeout(Duration::from_secs(5)).unwrap().unwrap();
        assert_eq!(updated.thread.len(), 4);
        assert_eq!(updated.thread[0].content, halo.context_excerpt);
        assert_eq!(updated.thread[1].content, halo.response_markdown);
        assert!(updated.thread[2]
            .content
            .contains("next progressive conceptual hint"));
        assert_eq!(updated.thread[3].hint_level, 1);
        assert_eq!(updated.citations.len(), 1);
        assert_eq!(updated.citations[0].page_id, source);
        assert_eq!(updated.citations[0].title, "Matrix Notes");
        let embedding = request_rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(embedding["model"], "test-embedding-model");
        let request = request_rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(request["messages"].as_array().unwrap().len(), 4);

        let _briefing_handle = engine
            .stream_weakness_briefing(
                "page".into(),
                page.clone(),
                Some(provider.id),
                None,
                Box::new(TestStream(tx)),
            )
            .unwrap();
        let briefing = rx.recv_timeout(Duration::from_secs(5)).unwrap().unwrap();
        assert_eq!(briefing.halo_id, "weakness_briefing");
        assert_eq!(briefing.page_id, page);
        assert_eq!(briefing.citations, updated.citations);
        assert_eq!(
            engine.vault.get_page_snapshot(&page).unwrap().halos.len(),
            1
        );
        let embedding = request_rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(embedding["model"], "test-embedding-model");
        let request = request_rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(request["messages"].as_array().unwrap().len(), 2);

        let sync: EmbeddingSyncReport =
            serde_json::from_str(&engine.sync_vault_embeddings_json(None).unwrap()).unwrap();
        assert_eq!(sync.model_id, "test-embedding-model");
        assert_eq!(sync.indexed_chunks, 2);
        assert_eq!(sync.failed_chunks, 0);
        assert!(engine
            .intel
            .list_chunks_needing_embedding(&sync.model_id, true, 64)
            .unwrap()
            .is_empty());
        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn ffi_end_to_end_local_workflow() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_e2e_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().to_string(),
            "UnitTest-PC".into(),
            Box::new(TestSecrets),
        )
        .unwrap();

        let welcome_json = engine.ensure_welcome_page_json().unwrap();
        let meta: salt_types::PageMeta = serde_json::from_str(&welcome_json).unwrap();

        let pts = vec![
            RawStrokePoint { x: 10.0, y: 10.0, pressure: 0.6, dt_ms: 0 },
            RawStrokePoint { x: 40.0, y: 30.0, pressure: 0.8, dt_ms: 4 },
            RawStrokePoint { x: 80.0, y: 50.0, pressure: 0.7, dt_ms: 4 },
        ];
        let raw_le = encode_raw_points_le(&pts);
        let stroke_res = engine
            .ingest_raw_stroke(
                meta.page_id.clone(),
                "main".into(),
                "pen".into(),
                0xFF1A1C1E,
                3.0,
                raw_le,
            )
            .unwrap();
        assert!(stroke_res.contains("vertices_xy"));

        let meshes_json = engine
            .get_canvas_meshes(meta.page_id.clone(), "main".into(), 0.0, 0.0, 200.0, 200.0, 1.0)
            .unwrap();
        assert!(meshes_json.contains("stroke_id"));

        // FTS5 search
        let hits = engine.search_notes_json("SaltNote".into(), 10).unwrap();
        assert!(hits.contains(&meta.page_id));

        // FSRS create + review
        let card_json = engine
            .create_flashcard(meta.page_id.clone(), None, "Q1".into(), "A1".into())
            .unwrap();
        let card: FlashCard = serde_json::from_str(&card_json).unwrap();
        let due_before = engine.list_due_cards_json().unwrap();
        assert!(due_before.contains(&card.card_id));

        let reviewed = engine
            .submit_card_review(meta.page_id.clone(), card.card_id.clone(), 3, 2500)
            .unwrap();
        assert!(reviewed.contains("\"reps\":1"));

        // Update & delete flashcard over FFI
        let edited_card_json = engine
            .update_flashcard(
                meta.page_id.clone(),
                card.card_id.clone(),
                "Q1 Updated".into(),
                "A1 Updated".into(),
            )
            .unwrap();
        assert!(edited_card_json.contains("Q1 Updated"));
        assert!(engine.list_all_cards_json().unwrap().contains("Q1 Updated"));
        engine
            .delete_flashcard(meta.page_id.clone(), card.card_id.clone())
            .unwrap();
        assert!(!engine.list_all_cards_json().unwrap().contains(&card.card_id));

        // Privacy hard-block over FFI
        engine
            .update_page_meta(meta.page_id.clone(), None, None, Some(true), None)
            .unwrap();

        struct NoopCb;
        impl HaloStreamCallback for NoopCb {
            fn on_delta(&self, _chunk: String) {}
            fn on_complete(&self, _full_markdown: String, _halo_json: String) {}
            fn on_error(&self, _code: String, _message: String) {}
        }
        let blocked = engine.trigger_text_halo(
            meta.page_id.clone(),
            "builtin.amber_expand".into(),
            0,
            "secret".into(),
            Some("openai-byok".into()),
            Some("zh-CN".into()),
            Box::new(NoopCb),
        );
        assert!(matches!(blocked, Err(FfiError::PrivacyBlocked { .. })));

        // Halo pin move & image transform via FFI
        let halo = HaloAnnotation {
            halo_id: "h-ffi-1".into(),
            page_id: meta.page_id.clone(),
            canvas_id: Some("main".into()),
            doc_id: None,
            preset_id: "builtin.amber_expand".into(),
            anchor_bbox: Some(RectF { min_x: 0.0, min_y: 0.0, max_x: 50.0, max_y: 50.0 }),
            anchor_text_offset: None,
            pin_x: Some(50.0),
            pin_y: Some(0.0),
            slice_cache_path: None,
            slice_asset_rel_path: None,
            context_excerpt: String::new(),
            response_markdown: "hi".into(),
            source_is_private: false,
            collapsed: false,
            fused: false,
            created_at_utc: now_utc_ms(),
            thread: Vec::new(),
            citations: Vec::new(),
        };
        engine.vault.upsert_halo(&halo).unwrap();
        let moved_json = engine
            .update_halo_pin(meta.page_id.clone(), "h-ffi-1".into(), 180.0, 95.0)
            .unwrap();
        assert!(moved_json.contains("180.0"));

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[tokio::test]
    async fn inbox_service_and_intel_service_uniffi_roundtrip() {
        let tmp = std::env::temp_dir().join(format!("saltnote_ffi_v02_{}", new_ulid()));
        let engine = SaltEngine::open(
            tmp.to_string_lossy().to_string(),
            "UnitTest-Phone".into(),
            Box::new(TestSecrets),
        )
        .unwrap();

        let page_json = engine
            .create_page("Linear Algebra".into(), "study".into(), false, "[]".into(), "# Eigenvalues".into())
            .unwrap();
        let page: salt_types::PageMeta = serde_json::from_str(&page_json).unwrap();

        let inbox = engine.inbox();
        let id = inbox
            .capture_item(InboxCaptureInput {
                kind: InboxKind::VoiceMemo,
                text_note: Some("Private voice note".into()),
                primary_media_bytes: Some(b"OGG_BYTES".to_vec()),
                primary_media_ext: Some("ogg".into()),
                thumb_webp_bytes: None,
                audio_duration_ms: 6_200,
                is_private: true,
            })
            .unwrap();
        assert!(id.starts_with("inbx_"));

        let listed = inbox.list_items(false, 20).unwrap();
        assert_eq!(listed.len(), 1);
        assert_eq!(listed[0].transcript_status, "waiting_for_lan_relay");

        // Enrich on #private offline must stay waiting_for_lan_relay without touching cloud
        let enriched = inbox.enrich_item(id.clone()).await.unwrap();
        assert_eq!(enriched.transcript_status, "waiting_for_lan_relay");

        inbox
            .consume_into_page(id.clone(), page.page_id.clone(), "blk_test".into())
            .unwrap();
        assert!(inbox.list_items(false, 20).unwrap().is_empty());
        assert_eq!(inbox.list_items(true, 20).unwrap()[0].state, "archived");

        engine
            .create_flashcard(page.page_id.clone(), None, "Eigenvalue def?".into(), "Av = lambda v".into())
            .unwrap();
        let plan = engine
            .intel()
            .build_micro_review_session(300, 2, true)
            .await
            .unwrap();
        assert_eq!(plan.budget_seconds, 300);
        assert_eq!(plan.total_due_count, 1);
        assert_eq!(plan.cards.len(), 1);
        assert_eq!(plan.cards[0].source_page_title, "Linear Algebra");

        let _ = std::fs::remove_dir_all(&tmp);
    }

    #[test]
    fn ffi_lan_pairing_and_batch_inbox_sync_roundtrip() {
        let base = std::env::temp_dir().join(format!("saltnote_ffi_lan_{}", new_ulid()));
        let phone = SaltEngine::open(
            base.join("phone").to_string_lossy().to_string(),
            "FFI-Phone".into(),
            Box::new(TestSecrets),
        )
        .unwrap();
        let pc = SaltEngine::open(
            base.join("pc").to_string_lossy().to_string(),
            "FFI-PC".into(),
            Box::new(TestSecrets),
        )
        .unwrap();

        let pc_info_json = pc.start_lan_p2p(false).unwrap();
        let pc_info: serde_json::Value = serde_json::from_str(&pc_info_json).unwrap();
        let pc_port = pc_info["port"].as_u64().unwrap() as u16;
        let pc_fp = pc_info["fingerprint"].as_str().unwrap().to_string();
        let pc_token = pc_info["pairing_token"].as_str().unwrap().to_string();

        phone
            .pair_with_lan_peer_json("127.0.0.1".into(), pc_port, pc_fp, pc_token)
            .unwrap();
        assert!(phone.list_paired_peers_json().unwrap().contains("FFI-PC"));
        assert!(pc.list_paired_peers_json().unwrap().contains("FFI-Phone"));

        let inbox_id = phone
            .inbox()
            .capture_item(InboxCaptureInput {
                kind: InboxKind::QuickText,
                text_note: Some("Auto sync via paired batch".into()),
                primary_media_bytes: None,
                primary_media_ext: None,
                thumb_webp_bytes: None,
                audio_duration_ms: 0,
                is_private: false,
            })
            .unwrap();
        assert!(inbox_id.starts_with("inbx_"));

        let batch_json = phone.sync_all_paired_lan_peers_json().unwrap();
        let batch: salt_types::LanBatchSyncReport = serde_json::from_str(&batch_json).unwrap();
        assert_eq!(batch.succeeded_peers, 1);
        assert_eq!(batch.total_sent_packets, 1);
        assert!(pc.get_inbox_sync_revision() >= 1);
        assert_eq!(pc.inbox().list_items(false, 10).unwrap().len(), 1);

        phone.stop_lan_p2p();
        pc.stop_lan_p2p();
        let _ = std::fs::remove_dir_all(&base);
    }
}
