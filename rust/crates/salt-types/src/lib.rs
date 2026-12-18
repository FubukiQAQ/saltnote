pub mod exam;
pub use exam::*;
pub mod plan;
pub use plan::*;
pub mod recovery;
pub use recovery::*;
mod learning_map;
mod reading;
mod recall;
mod workflow;

pub use learning_map::*;
pub use reading::*;
pub use recall::*;
pub use workflow::*;

use chrono::Utc;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::net::IpAddr;
use thiserror::Error;
use ulid::Ulid;
use url::Url;

/// Core error type shared across all SaltNote Rust crates and exposed over UniFFI.
#[derive(Debug, Error, Clone, Serialize, Deserialize)]
pub enum SaltError {
    #[error("Privacy policy blocked outbound request to {endpoint}: {reason}")]
    PrivacyBlocked { endpoint: String, reason: String },

    #[error("Vault not initialized: {0}")]
    VaultNotInitialized(String),

    #[error("Page not found: {0}")]
    PageNotFound(String),

    #[error("Invalid input: {0}")]
    InvalidInput(String),

    #[error("Secret not found for handle: {0}")]
    SecretNotFound(String),

    #[error("CRDT error: {0}")]
    Crdt(String),

    #[error("IO error: {0}")]
    Io(String),

    #[error("Database error: {0}")]
    Database(String),

    #[error("Network error: {0}")]
    Network(String),

    #[error("Sync error: {0}")]
    Sync(String),

    #[error("Rate limited, retry after {retry_after_secs}s")]
    RateLimited { retry_after_secs: u64 },

    #[error("{code}: {message}")]
    PdfExtraction { code: PdfErrorCode, message: String },

    #[error("Invalid study draft: {0}")]
    InvalidStudyDraft(String),

    #[error("Workflow conflict: {0}")]
    WorkflowConflict(String),

    #[error("Operation cancelled")]
    Cancelled,
    #[error("Stale revision (expected {expected}, actual {actual}): {detail}")]
    StaleRevision { expected: u64, actual: u64, detail: String },
    #[error("Source changed: {0}")]
    SourceChanged(String),
    #[error("Insufficient space (required {required_bytes}, available {available_bytes})")]
    InsufficientSpace { required_bytes: u64, available_bytes: u64 },
    #[error("Unsupported format: {0}")]
    UnsupportedFormat(String),
    #[error("Verification failed: {0}")]
    VerificationFailed(String),
    #[error("Write failed: {0}")]
    WriteFailed(String),
    #[error("Commit unknown ({operation_id}): {detail}")]
    CommitUnknown { operation_id: String, detail: String },
    #[error("Saved, index pending ({operation_id}): {detail}")]
    SavedIndexPending { operation_id: String, detail: String },
}

impl SaltError {
    pub fn stable_error_code(&self) -> &'static str {
        match self {
            Self::PrivacyBlocked { .. } => "privacy_blocked",
            Self::VaultNotInitialized(_) => "vault_not_initialized",
            Self::PageNotFound(_) => "page_not_found",
            Self::InvalidInput(_) => "invalid_input",
            Self::SecretNotFound(_) => "secret_not_found",
            Self::Crdt(_) => "crdt_error",
            Self::Io(_) => "io_error",
            Self::Database(_) => "database_error",
            Self::Network(_) => "network_error",
            Self::Sync(_) => "sync_error",
            Self::RateLimited { .. } => "rate_limited",
            Self::PdfExtraction { code, .. } => code.as_str(),
            Self::InvalidStudyDraft(_) => "invalid_study_draft",
            Self::WorkflowConflict(_) => "workflow_conflict",
            Self::Cancelled => "cancelled",
            Self::StaleRevision { .. } => "stale_revision",
            Self::SourceChanged(_) => "source_changed",
            Self::InsufficientSpace { .. } => "insufficient_space",
            Self::UnsupportedFormat(_) => "unsupported_format",
            Self::VerificationFailed(_) => "verification_failed",
            Self::WriteFailed(_) => "write_failed",
            Self::CommitUnknown { .. } => "commit_unknown",
            Self::SavedIndexPending { .. } => "saved_index_pending",
        }
    }
}

pub type SaltResult<T> = Result<T, SaltError>;

pub fn new_ulid() -> String {
    Ulid::new().to_string()
}

pub fn now_utc_ms() -> i64 {
    Utc::now().timestamp_millis()
}

pub fn sha256_hex(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    hex::encode(hasher.finalize())
}

// ============================================================================
// Page & Vault Models
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PageMode {
    Journal,
    Study,
}

impl Default for PageMode {
    fn default() -> Self {
        Self::Study
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageMeta {
    pub page_id: String,
    pub title: String,
    pub mode: PageMode,
    pub is_private: bool,
    pub tags: Vec<String>,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    #[serde(default)]
    pub is_deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageCanvasSummary {
    pub canvas_id: String,
    pub title: String,
    pub sort_order: i64,
    pub stroke_count: u32,
    pub image_count: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageDocumentSummary {
    pub doc_id: String,
    pub title: String,
    pub sort_order: i64,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageDocumentSnapshot {
    pub doc_id: String,
    pub title: String,
    pub body_markdown: String,
    pub sort_order: i64,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MaterialKind {
    Pdf,
    Ppt,
    Docx,
    Xlsx,
    Image,
    Audio,
    Archive,
    Other,
}

impl MaterialKind {
    pub fn from_extension(ext: &str) -> Self {
        match trim_extension(ext).to_ascii_lowercase().as_str() {
            "pdf" => Self::Pdf,
            "ppt" | "pptx" | "odp" | "key" => Self::Ppt,
            "doc" | "docx" | "odt" | "rtf" => Self::Docx,
            "xls" | "xlsx" | "csv" | "ods" => Self::Xlsx,
            "png" | "jpg" | "jpeg" | "webp" | "svg" | "gif" | "bmp" => Self::Image,
            "mp3" | "wav" | "ogg" | "opus" | "m4a" | "flac" => Self::Audio,
            "zip" | "tar" | "gz" | "7z" | "rar" => Self::Archive,
            _ => Self::Other,
        }
    }

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Pdf => "pdf",
            Self::Ppt => "ppt",
            Self::Docx => "docx",
            Self::Xlsx => "xlsx",
            Self::Image => "image",
            Self::Audio => "audio",
            Self::Archive => "archive",
            Self::Other => "other",
        }
    }
}

pub fn sanitize_material_ext(ext: &str) -> String {
    let clean: String = extension_chars(ext).take(12).collect();
    if clean.is_empty() {
        "bin".into()
    } else {
        clean
    }
}

fn extension_chars(ext: &str) -> impl Iterator<Item = char> + '_ {
    trim_extension(ext)
        .chars()
        .filter(char::is_ascii_alphanumeric)
        .map(|c| c.to_ascii_lowercase())
}

fn trim_extension(ext: &str) -> &str {
    ext.trim().trim_start_matches('.')
}

pub fn mime_type_for_extension(ext: &str) -> &'static str {
    match trim_extension(ext).to_ascii_lowercase().as_str() {
        "pdf" => "application/pdf",
        "ppt" => "application/vnd.ms-powerpoint",
        "pptx" => "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "doc" => "application/msword",
        "docx" => "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" => "application/vnd.ms-excel",
        "xlsx" => "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "csv" => "text/csv",
        "txt" => "text/plain",
        "md" => "text/markdown",
        "json" => "application/json",
        "zip" => "application/zip",
        "png" => "image/png",
        "jpg" | "jpeg" => "image/jpeg",
        "webp" => "image/webp",
        "ogg" => "audio/ogg",
        "mp3" => "audio/mpeg",
        "wav" => "audio/wav",
        "m4a" => "audio/mp4",
        _ => "application/octet-stream",
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum MaterialStorageMode {
    #[default]
    LocalLink,
    VaultAsset,
}

impl MaterialStorageMode {
    pub fn as_str(&self) -> &'static str {
        match self {
            Self::LocalLink => "local_link",
            Self::VaultAsset => "vault_asset",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageMaterial {
    pub material_id: String,
    pub page_id: String,
    pub title: String,
    pub file_name: String,
    pub file_ext: String,
    pub mime_type: String,
    pub kind: MaterialKind,
    #[serde(default)]
    pub storage_mode: MaterialStorageMode,
    #[serde(default)]
    pub asset_rel_path: Option<String>,
    #[serde(default)]
    pub asset_hash: Option<String>,
    #[serde(default)]
    pub file_size_bytes: u64,
    #[serde(default)]
    pub source_device_id: String,
    #[serde(default)]
    pub source_device_name: String,
    #[serde(default)]
    pub note: String,
    #[serde(default)]
    pub sort_order: i64,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageMaterialSummary {
    pub material_id: String,
    pub title: String,
    pub file_name: String,
    pub file_ext: String,
    pub kind: MaterialKind,
    #[serde(default)]
    pub storage_mode: MaterialStorageMode,
    #[serde(default)]
    pub sort_order: i64,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LocalMaterialBinding {
    pub material_id: String,
    pub local_uri_or_path: String,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialItemView {
    pub material: PageMaterial,
    pub page_title: String,
    pub page_is_private: bool,
    #[serde(default)]
    pub local_uri_or_path: Option<String>,
    #[serde(default)]
    pub vault_asset_ready: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PageSummary {
    pub meta: PageMeta,
    pub snippet: String,
    pub stroke_count: u32,
    pub card_count: u32,
    pub markdown_file: String,
    #[serde(default)]
    pub canvases: Vec<PageCanvasSummary>,
    #[serde(default)]
    pub documents: Vec<PageDocumentSummary>,
    #[serde(default)]
    pub materials: Vec<PageMaterialSummary>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PageSnapshot {
    pub meta: PageMeta,
    pub body_markdown: String,
    pub canvases: Vec<CanvasSnapshot>,
    #[serde(default)]
    pub documents: Vec<PageDocumentSnapshot>,
    #[serde(default)]
    pub materials: Vec<PageMaterial>,
    pub halos: Vec<HaloAnnotation>,
    pub cards: Vec<FlashCard>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub material_source_refs: BTreeMap<String, MaterialSourceRef>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub card_source_refs: BTreeMap<String, Vec<String>>,
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub workflow_receipts: BTreeMap<String, WorkflowCommitReceipt>,
}

pub fn default_pen_palette_argb() -> Vec<u32> {
    vec![0xFF191C1E, 0xFF1A657A, 0xFFC62828, 0xFF2E7D32, 0xFF6A1B9A]
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecentPageVisit {
    pub page_id: String,
    pub visited_at_utc: i64,
    #[serde(default)]
    pub last_mode: Option<String>,
    #[serde(default)]
    pub last_canvas_id: Option<String>,
    #[serde(default)]
    pub last_doc_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecentCardVisit {
    pub card_id: String,
    pub page_id: String,
    pub visited_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LocalUiPrefs {
    #[serde(default = "default_pen_palette_argb")]
    pub pen_palette_argb: Vec<u32>,
    #[serde(default)]
    pub recent_custom_colors_argb: Vec<u32>,
    #[serde(default)]
    pub recent_pages: Vec<RecentPageVisit>,
    #[serde(default)]
    pub recent_cards: Vec<RecentCardVisit>,
    #[serde(default = "default_true")]
    pub editor_auto_pair_delimiters: bool,
    #[serde(default)]
    pub default_material_storage_mode: MaterialStorageMode,
    #[serde(default)]
    pub default_stylus_only_mode: bool,
    #[serde(default = "default_document_layout")]
    pub default_document_layout: String,
}

impl Default for LocalUiPrefs {
    fn default() -> Self {
        Self {
            pen_palette_argb: default_pen_palette_argb(),
            recent_custom_colors_argb: Vec::new(),
            recent_pages: Vec::new(),
            recent_cards: Vec::new(),
            editor_auto_pair_delimiters: default_true(),
            default_material_storage_mode: MaterialStorageMode::default(),
            default_stylus_only_mode: false,
            default_document_layout: default_document_layout(),
        }
    }
}

fn default_document_layout() -> String {
    "split".into()
}

// ============================================================================
// Canvas, Ink, and Spatial Geometry Models
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum BrushKind {
    Pen,
    Highlighter,
    Eraser,
    HaloAmber,
    HaloGlacier,
    HaloMineral,
    HaloEmerald,
}

impl BrushKind {
    pub fn is_halo(self) -> bool {
        matches!(
            self,
            BrushKind::HaloAmber
                | BrushKind::HaloGlacier
                | BrushKind::HaloMineral
                | BrushKind::HaloEmerald
        )
    }

    pub fn halo_preset_id(self) -> Option<&'static str> {
        match self {
            BrushKind::HaloAmber => Some("builtin.amber_expand"),
            BrushKind::HaloGlacier => Some("builtin.glacier_card"),
            BrushKind::HaloMineral => Some("builtin.mineral_ocr"),
            BrushKind::HaloEmerald => Some("builtin.emerald_tutor"),
            _ => None,
        }
    }
}

/// Raw 240Hz wet-ink sample transferred from Android/Desktop UI over UniFFI.
/// Wire layout: 16 bytes little-endian (`f32 x`, `f32 y`, `f32 pressure`, `u32 dt_ms`).
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct RawStrokePoint {
    pub x: f32,
    pub y: f32,
    pub pressure: f32,
    pub dt_ms: u32,
}

pub const RAW_POINT_STRIDE_BYTES: usize = 16;

pub fn encode_raw_points_le(points: &[RawStrokePoint]) -> Vec<u8> {
    let mut out = Vec::with_capacity(points.len() * RAW_POINT_STRIDE_BYTES);
    for p in points {
        out.extend_from_slice(&p.x.to_le_bytes());
        out.extend_from_slice(&p.y.to_le_bytes());
        out.extend_from_slice(&p.pressure.to_le_bytes());
        out.extend_from_slice(&p.dt_ms.to_le_bytes());
    }
    out
}

pub fn decode_raw_points_le(bytes: &[u8]) -> SaltResult<Vec<RawStrokePoint>> {
    if bytes.len() % RAW_POINT_STRIDE_BYTES != 0 {
        return Err(SaltError::InvalidInput(format!(
            "Raw stroke buffer length {} is not a multiple of {} bytes",
            bytes.len(),
            RAW_POINT_STRIDE_BYTES
        )));
    }
    let count = bytes.len() / RAW_POINT_STRIDE_BYTES;
    let mut out = Vec::with_capacity(count);
    for chunk in bytes.chunks_exact(RAW_POINT_STRIDE_BYTES) {
        let x = f32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]);
        let y = f32::from_le_bytes([chunk[4], chunk[5], chunk[6], chunk[7]]);
        let pressure = f32::from_le_bytes([chunk[8], chunk[9], chunk[10], chunk[11]]);
        let dt_ms = u32::from_le_bytes([chunk[12], chunk[13], chunk[14], chunk[15]]);
        if !x.is_finite() || !y.is_finite() || !pressure.is_finite() {
            return Err(SaltError::InvalidInput(
                "Non-finite floating point value in stroke buffer".into(),
            ));
        }
        out.push(RawStrokePoint {
            x,
            y,
            pressure: pressure.clamp(0.0, 1.0),
            dt_ms,
        });
    }
    Ok(out)
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct RectF {
    pub min_x: f32,
    pub min_y: f32,
    pub max_x: f32,
    pub max_y: f32,
}

impl RectF {
    pub fn from_point(x: f32, y: f32) -> Self {
        Self {
            min_x: x,
            min_y: y,
            max_x: x,
            max_y: y,
        }
    }

    pub fn from_points(points: &[(f32, f32)]) -> Option<Self> {
        let first = *points.first()?;
        let mut r = Self::from_point(first.0, first.1);
        for &(x, y) in &points[1..] {
            r.include_point(x, y);
        }
        Some(r)
    }

    pub fn include_point(&mut self, x: f32, y: f32) {
        if x < self.min_x {
            self.min_x = x;
        }
        if y < self.min_y {
            self.min_y = y;
        }
        if x > self.max_x {
            self.max_x = x;
        }
        if y > self.max_y {
            self.max_y = y;
        }
    }

    pub fn union(&self, other: &RectF) -> RectF {
        RectF {
            min_x: self.min_x.min(other.min_x),
            min_y: self.min_y.min(other.min_y),
            max_x: self.max_x.max(other.max_x),
            max_y: self.max_y.max(other.max_y),
        }
    }

    pub fn width(&self) -> f32 {
        (self.max_x - self.min_x).max(0.0)
    }

    pub fn height(&self) -> f32 {
        (self.max_y - self.min_y).max(0.0)
    }

    pub fn expand_by(&self, pad_x: f32, pad_y: f32) -> RectF {
        RectF {
            min_x: self.min_x - pad_x,
            min_y: self.min_y - pad_y,
            max_x: self.max_x + pad_x,
            max_y: self.max_y + pad_y,
        }
    }

    /// Expand bounding box symmetrically by `ratio` (e.g., 0.12 for 12% padding).
    pub fn expand_ratio(&self, ratio: f32) -> RectF {
        let pad_x = (self.width() * ratio).max(8.0);
        let pad_y = (self.height() * ratio).max(8.0);
        self.expand_by(pad_x, pad_y)
    }

    pub fn intersects(&self, other: &RectF) -> bool {
        self.min_x <= other.max_x
            && self.max_x >= other.min_x
            && self.min_y <= other.max_y
            && self.max_y >= other.min_y
    }

    pub fn translated(&self, tx: f32, ty: f32, sx: f32, sy: f32) -> RectF {
        let x1 = self.min_x * sx + tx;
        let x2 = self.max_x * sx + tx;
        let y1 = self.min_y * sy + ty;
        let y2 = self.max_y * sy + ty;
        RectF {
            min_x: x1.min(x2),
            min_y: y1.min(y2),
            max_x: x1.max(x2),
            max_y: y1.max(y2),
        }
    }
}

/// Compact delta-compressed immutable stroke stored in Loro CRDT.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct DeltaStroke {
    pub stroke_id: String,
    pub brush: BrushKind,
    pub color_argb: u32,
    pub base_width: f32,
    pub origin_x: f32,
    pub origin_y: f32,
    /// Fixed-point subpixel quantization factor (e.g. 4.0 => 0.25px resolution).
    pub quant_scale: f32,
    pub dx: Vec<i16>,
    pub dy: Vec<i16>,
    /// Pressure quantized to 0..=255.
    pub pressure_q: Vec<u8>,
    pub dt_ms: Vec<u16>,
    pub bbox: RectF,
    pub created_at_utc: i64,
}

impl DeltaStroke {
    /// Decompress back into canvas-space `(x, y, pressure, dt_ms)` samples.
    pub fn decode_points(&self) -> Vec<RawStrokePoint> {
        let n = self.dx.len();
        let mut pts = Vec::with_capacity(n);
        let mut cur_x = self.origin_x;
        let mut cur_y = self.origin_y;
        let inv = if self.quant_scale > 0.0 {
            1.0 / self.quant_scale
        } else {
            1.0
        };
        for i in 0..n {
            cur_x += (self.dx[i] as f32) * inv;
            cur_y += (self.dy[i] as f32) * inv;
            let p = self.pressure_q.get(i).copied().unwrap_or(128) as f32 / 255.0;
            let dt = self.dt_ms.get(i).copied().unwrap_or(4) as u32;
            pts.push(RawStrokePoint {
                x: cur_x,
                y: cur_y,
                pressure: p,
                dt_ms: dt,
            });
        }
        pts
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct StrokeTransform {
    pub stroke_id: String,
    pub tx: f32,
    pub ty: f32,
    pub scale_x: f32,
    pub scale_y: f32,
    pub deleted: bool,
    pub updated_at_utc: i64,
}

impl Default for StrokeTransform {
    fn default() -> Self {
        Self {
            stroke_id: String::new(),
            tx: 0.0,
            ty: 0.0,
            scale_x: 1.0,
            scale_y: 1.0,
            deleted: false,
            updated_at_utc: 0,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CanvasImageNode {
    pub image_id: String,
    pub asset_hash: String,
    pub asset_rel_path: String,
    pub x: f32,
    pub y: f32,
    pub width: f32,
    pub height: f32,
    pub deleted: bool,
    pub updated_at_utc: i64,
}

impl CanvasImageNode {
    pub fn bbox(&self) -> RectF {
        RectF {
            min_x: self.x,
            min_y: self.y,
            max_x: self.x + self.width,
            max_y: self.y + self.height,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct CanvasSnapshot {
    pub canvas_id: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub sort_order: i64,
    #[serde(default)]
    pub created_at_utc: i64,
    #[serde(default)]
    pub is_inline: bool,
    #[serde(default)]
    pub deleted: bool,
    pub strokes: Vec<DeltaStroke>,
    pub transforms: Vec<StrokeTransform>,
    pub images: Vec<CanvasImageNode>,
}

/// Triangle strip mesh generated by `salt-canvas`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TessellatedMesh {
    pub stroke_id: String,
    pub brush: BrushKind,
    pub color_argb: u32,
    /// Interleaved `[x0, y0, x1, y1, ...]` triangle strip vertices.
    pub vertices_xy: Vec<f32>,
    pub bbox: RectF,
}

/// High-precision WYSIWYG vector stroke polyline returned to CMP for native-DPI anti-aliased Bezier rendering.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RenderStroke {
    pub stroke_id: String,
    pub brush: BrushKind,
    pub color_argb: u32,
    pub base_width: f32,
    /// Interleaved `[x0, y0, p0, x1, y1, p1, ...]` in world space.
    pub points_xyp: Vec<f32>,
    pub bbox: RectF,
}

// ============================================================================
// Salt Halo & BYOK AI Router Models
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum VisionPolicy {
    /// Use text-only prompt if lasso hits clean text; slice WebP when ink/images are enclosed.
    TextShortCircuitIfClean,
    /// Always capture WebP visual slice (e.g., OCR preset).
    ForceWebpSlice,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum HaloOutputMode {
    MarkdownExpand,
    FlashcardJson,
    OcrMarkdown,
    SocraticTutor,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HaloPreset {
    pub preset_id: String,
    pub name: String,
    pub color_hex: String,
    pub color_argb: u32,
    pub vision_policy: VisionPolicy,
    pub output_mode: HaloOutputMode,
    pub system_prompt: String,
}

pub fn default_halo_presets() -> Vec<HaloPreset> {
    vec![
        HaloPreset {
            preset_id: "builtin.amber_expand".into(),
            name: "琥珀黄 · 概念扩充".into(),
            color_hex: "#F5C242".into(),
            color_argb: 0xFFF5C242,
            vision_policy: VisionPolicy::TextShortCircuitIfClean,
            output_mode: HaloOutputMode::MarkdownExpand,
            system_prompt: "You are SaltNote's study assistant. Provide a crisp Markdown explanation, intuitive analogy, and key takeaways for the circled note region. Use standard LaTeX delimiters ($...$ for inline math, $$...$$ for display math) for all mathematical formulas instead of code blocks. Keep it structured and concise.".into(),
        },
        HaloPreset {
            preset_id: "builtin.glacier_card".into(),
            name: "冰川蓝 · 提炼闪卡".into(),
            color_hex: "#4EA8DE".into(),
            color_argb: 0xFF4EA8DE,
            vision_policy: VisionPolicy::TextShortCircuitIfClean,
            output_mode: HaloOutputMode::FlashcardJson,
            system_prompt: "Extract 1 to 3 high-value spaced-repetition flashcards from the circled content. You may use Markdown and standard LaTeX ($...$ / $$...$$) inside front and back values. Respond ONLY with a valid JSON array of objects containing {\"front\": \"...\", \"back\": \"...\"}.".into(),
        },
        HaloPreset {
            preset_id: "builtin.mineral_ocr".into(),
            name: "矿石灰 · 笔迹清洗 OCR".into(),
            color_hex: "#8D99AE".into(),
            color_argb: 0xFF8D99AE,
            vision_policy: VisionPolicy::ForceWebpSlice,
            output_mode: HaloOutputMode::OcrMarkdown,
            system_prompt: "You are a strict verbatim OCR transcriber. Output ONLY the exact text and mathematical formulas visible in the image, formatted cleanly in Markdown with standard LaTeX delimiters ($...$ for inline math, $$...$$ on separate lines for display math). Preserve the original language. NEVER add explanations, commentary, solutions, interpretations, summaries, greetings, or closing remarks.".into(),
        },
        HaloPreset {
            preset_id: "builtin.emerald_tutor".into(),
            name: "翡翠绿 · 苏格拉底诊断".into(),
            color_hex: "#2A9D8F".into(),
            color_argb: 0xFF2A9D8F,
            vision_policy: VisionPolicy::TextShortCircuitIfClean,
            output_mode: HaloOutputMode::SocraticTutor,
            system_prompt: "You are a Socratic learning coach. Inspect the circled handwriting, derivation, or excerpt carefully. Never give the full final answer on the first turn. Pinpoint the exact step, assumption, or concept that is sound or diverges. Give one focused Level-1 conceptual hint, then ask one guiding question so the learner can discover the fix. Use standard LaTeX delimiters ($...$ / $$...$$). Cite genuinely relevant Vault references as [[page_id|Title]] when supplied.".into(),
        },
    ]
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FlashcardDraft {
    pub front: String,
    pub back: String,
}

/// Parses 1..=3 Q/A flashcard drafts returned by `builtin.glacier_card` (supports raw JSON,
/// fenced ```json blocks, and Q:/A: markdown fallbacks).
pub fn parse_flashcard_drafts(raw_output: &str) -> Vec<FlashcardDraft> {
    let trimmed = raw_output.trim();
    let json_candidate = if let Some(start) = trimmed.find('[') {
        if let Some(end) = trimmed.rfind(']') {
            &trimmed[start..=end]
        } else {
            trimmed
        }
    } else {
        trimmed
    };

    if let Ok(mut parsed) = serde_json::from_str::<Vec<FlashcardDraft>>(json_candidate) {
        parsed.retain(|c| !c.front.trim().is_empty() && !c.back.trim().is_empty());
        parsed.truncate(3);
        if !parsed.is_empty() {
            return parsed;
        }
    }

    let mut drafts = Vec::new();
    let mut cur_q = String::new();
    let mut cur_a = String::new();
    for line in trimmed.lines() {
        let l = line.trim();
        if let Some(q) = l
            .strip_prefix("Q:")
            .or_else(|| l.strip_prefix("问："))
            .or_else(|| l.strip_prefix("**Q**:"))
        {
            if !cur_q.is_empty() && !cur_a.is_empty() {
                drafts.push(FlashcardDraft {
                    front: cur_q.trim().to_string(),
                    back: cur_a.trim().to_string(),
                });
                cur_a.clear();
            }
            cur_q = q.trim().to_string();
        } else if let Some(a) = l
            .strip_prefix("A:")
            .or_else(|| l.strip_prefix("答："))
            .or_else(|| l.strip_prefix("**A**:"))
        {
            cur_a = a.trim().to_string();
        }
    }
    if !cur_q.is_empty() && !cur_a.is_empty() {
        drafts.push(FlashcardDraft {
            front: cur_q.trim().to_string(),
            back: cur_a.trim().to_string(),
        });
    }
    drafts.truncate(3);
    drafts
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum HaloTurnRole {
    User,
    Assistant,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HaloCitation {
    pub page_id: String,
    pub title: String,
    pub heading: String,
    pub excerpt: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct HaloTurn {
    pub turn_id: String,
    pub role: HaloTurnRole,
    pub content: String,
    #[serde(default)]
    pub hint_level: u8,
    #[serde(default)]
    pub citations: Vec<HaloCitation>,
    pub created_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct HaloAnnotation {
    pub halo_id: String,
    pub page_id: String,
    pub canvas_id: Option<String>,
    #[serde(default)]
    pub doc_id: Option<String>,
    pub preset_id: String,
    pub anchor_bbox: Option<RectF>,
    pub anchor_text_offset: Option<u32>,
    #[serde(default)]
    pub pin_x: Option<f32>,
    #[serde(default)]
    pub pin_y: Option<f32>,
    pub slice_cache_path: Option<String>,
    #[serde(default)]
    pub slice_asset_rel_path: Option<String>,
    pub context_excerpt: String,
    pub response_markdown: String,
    #[serde(default)]
    pub source_is_private: bool,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub thread: Vec<HaloTurn>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub citations: Vec<HaloCitation>,
    pub collapsed: bool,
    pub fused: bool,
    pub created_at_utc: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AiProviderKind {
    OpenAiCompatible,
    Anthropic,
    Gemini,
    OllamaLocal,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ProviderConfig {
    pub id: String,
    pub name: String,
    pub kind: AiProviderKind,
    pub base_url: String,
    pub model: String,
    /// Must be a handle like `vault://openai_primary` (or empty for local unauthenticated Ollama).
    /// Raw API keys are strictly forbidden in `router.json`.
    pub api_key_ref: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiscoveredModel {
    pub id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub display_name: Option<String>,
    /// Capabilities explicitly reported by the provider protocol.
    /// Empty means capabilities are not verified by protocol metadata.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub capabilities: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub owned_by: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ModelDiscoveryResult {
    pub models: Vec<DiscoveredModel>,
    #[serde(default)]
    pub truncated: bool,
}

fn default_ui_language() -> String {
    "system".into()
}

fn default_ai_output_language() -> String {
    "follow_ui".into()
}

fn default_audio_provider() -> String {
    "gemini-byok".into()
}

pub fn ai_language_display_name(code: &str) -> Option<&'static str> {
    let norm = code.trim().to_ascii_lowercase();
    match norm.as_str() {
        "" | "system" | "follow_ui" | "auto" => None,
        "zh-cn" | "zh_cn" | "zh-hans" | "zh" => Some("Simplified Chinese (简体中文)"),
        "zh-tw" | "zh_tw" | "zh-hk" | "zh-hant" => Some("Traditional Chinese (繁體中文)"),
        "en" | "en-us" | "en-gb" => Some("English"),
        "ja" | "ja-jp" => Some("Japanese (日本語)"),
        "ko" | "ko-kr" => Some("Korean (한국어)"),
        _ => None,
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RouterConfig {
    pub default_text_provider: String,
    pub default_vision_provider: String,
    #[serde(default = "default_audio_provider")]
    pub default_audio_provider: String,
    #[serde(default)]
    pub local_whisper_url: String,
    #[serde(default)]
    pub salt_relay_enabled: bool,
    #[serde(default = "default_ui_language")]
    pub ui_language: String,
    #[serde(default = "default_ai_output_language")]
    pub ai_output_language: String,
    #[serde(default = "default_true")]
    pub vault_grounding_enabled: bool,
    #[serde(default)]
    pub default_embedding_provider: String,
    #[serde(default)]
    pub embedding_model: String,
    pub providers: Vec<ProviderConfig>,
}

impl Default for RouterConfig {
    fn default() -> Self {
        Self {
            default_text_provider: "ollama-local".into(),
            default_vision_provider: "ollama-local".into(),
            default_audio_provider: default_audio_provider(),
            local_whisper_url: String::new(),
            salt_relay_enabled: false,
            ui_language: default_ui_language(),
            ai_output_language: default_ai_output_language(),
            vault_grounding_enabled: true,
            default_embedding_provider: String::new(),
            embedding_model: String::new(),
            providers: vec![
                ProviderConfig {
                    id: "ollama-local".into(),
                    name: "Ollama".into(),
                    kind: AiProviderKind::OllamaLocal,
                    base_url: "http://127.0.0.1:11434/v1".into(),
                    model: "qwen2.5vl:7b".into(),
                    api_key_ref: String::new(),
                },
                ProviderConfig {
                    id: "openai-byok".into(),
                    name: "OpenAI".into(),
                    kind: AiProviderKind::OpenAiCompatible,
                    base_url: "https://api.openai.com/v1".into(),
                    model: "gpt-4o-mini".into(),
                    api_key_ref: "vault://openai_api_key".into(),
                },
                ProviderConfig {
                    id: "anthropic-byok".into(),
                    name: "Anthropic Claude".into(),
                    kind: AiProviderKind::Anthropic,
                    base_url: "https://api.anthropic.com".into(),
                    model: "claude-3-5-sonnet-latest".into(),
                    api_key_ref: "vault://anthropic_api_key".into(),
                },
                ProviderConfig {
                    id: "gemini-byok".into(),
                    name: "Google Gemini".into(),
                    kind: AiProviderKind::Gemini,
                    base_url: "https://generativelanguage.googleapis.com".into(),
                    model: "gemini-2.5-flash".into(),
                    api_key_ref: "vault://gemini_api_key".into(),
                },
            ],
        }
    }
}

/// Validates that a `RouterConfig` does not accidentally leak raw API keys before writing to disk.
pub fn validate_router_config_no_plaintext_keys(cfg: &RouterConfig) -> SaltResult<()> {
    for p in &cfg.providers {
        let r = p.api_key_ref.trim();
        if r.is_empty() {
            continue;
        }
        if !r.starts_with("vault://")
            || r.contains("sk-")
            || r.contains("AIza")
            || r.contains("sk-ant-")
        {
            return Err(SaltError::InvalidInput(format!(
                "Provider '{}' api_key_ref must be a 'vault://<key_id>' handle, never a plaintext secret",
                p.id
            )));
        }
    }
    Ok(())
}

/// Checks if a URL resolves to loopback (`localhost`, `127.0.0.0/8`, `::1`) or RFC1918 LAN IP.
pub fn is_local_or_rfc1918_endpoint(raw_url: &str) -> bool {
    let Ok(url) = Url::parse(raw_url) else {
        return false;
    };
    let Some(host) = url.host_str() else {
        return false;
    };
    let host_lower = host.trim_matches(|c| c == '[' || c == ']').to_ascii_lowercase();
    if host_lower == "localhost" || host_lower.ends_with(".local") {
        return true;
    }
    if let Ok(ip) = host_lower.parse::<IpAddr>() {
        return match ip {
            IpAddr::V4(v4) => {
                v4.is_loopback()
                    || v4.is_private() // 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16
                    || v4.is_link_local()
            }
            IpAddr::V6(v6) => {
                v6.is_loopback() || (v6.segments()[0] & 0xfe00 == 0xfc00) // fc00::/7 ULA
            }
        };
    }
    false
}

/// Redacts API keys, Authorization headers, and sensitive tokens before writing logs or crash reports.
pub fn redact_sensitive_text(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for line in input.lines() {
        let lower = line.to_ascii_lowercase();
        if lower.contains("authorization:")
            || lower.contains("x-api-key:")
            || lower.contains("x-goog-api-key:")
            || lower.contains("api-key:")
        {
            if let Some((k, _)) = line.split_once(':') {
                out.push_str(k);
                out.push_str(": [REDACTED]\n");
                continue;
            }
        }
        let cleaned = redact_inline_tokens(line);
        out.push_str(&cleaned);
        out.push('\n');
    }
    if !input.ends_with('\n') && out.ends_with('\n') {
        out.pop();
    }
    out
}

fn redact_inline_tokens(line: &str) -> String {
    let mut result = String::with_capacity(line.len());
    let chars: Vec<char> = line.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let rest: String = chars[i..].iter().collect();
        let matched_prefix = if rest.starts_with("sk-ant-") {
            Some("sk-ant-")
        } else if rest.starts_with("sk-") {
            Some("sk-")
        } else if rest.starts_with("AIza") {
            Some("AIza")
        } else if rest.starts_with("Bearer ") {
            Some("Bearer ")
        } else {
            None
        };
        if let Some(prefix) = matched_prefix {
            if prefix == "Bearer " {
                result.push_str("Bearer [REDACTED]");
            } else {
                result.push_str("[REDACTED_KEY]");
            }
            i += prefix.len();
            while i < chars.len()
                && (chars[i].is_ascii_alphanumeric() || matches!(chars[i], '-' | '_' | '.'))
            {
                i += 1;
            }
        } else {
            result.push(chars[i]);
            i += 1;
        }
    }
    result
}

// ============================================================================
// Sync Models
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceState {
    pub device_id: String,
    pub device_name: String,
    pub last_seq: u64,
    pub peer_watermarks: BTreeMap<String, u64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeltaEntry {
    pub seq: u64,
    pub filename: String,
    pub sha256: String,
    pub size_bytes: u64,
    pub page_id: String,
    pub created_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DeviceManifest {
    pub device_id: String,
    pub device_name: String,
    pub latest_seq: u64,
    pub updated_at_utc: i64,
    pub deltas: Vec<DeltaEntry>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WebDavConfig {
    pub endpoint: String,
    pub root_path: String,
    pub username: String,
    pub password_key_ref: String,
    pub enabled: bool,
}

impl Default for WebDavConfig {
    fn default() -> Self {
        Self {
            endpoint: String::new(),
            root_path: "/SaltNoteVault".into(),
            username: String::new(),
            password_key_ref: "vault://webdav_password".into(),
            enabled: false,
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncReport {
    pub uploaded_deltas: u32,
    pub downloaded_deltas: u32,
    pub uploaded_assets: u32,
    pub downloaded_assets: u32,
    #[serde(default)]
    pub deferred_assets: u32,
    pub retried_429_count: u32,
    pub errors: Vec<String>,
}

pub const METERED_MAX_ASSET_BYTES: u64 = 2 * 1024 * 1024;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct SyncNetworkPolicy {
    pub allow_large_assets: bool,
    pub max_asset_bytes: u64,
    pub prefer_lightweight: bool,
}

impl Default for SyncNetworkPolicy {
    fn default() -> Self {
        Self {
            allow_large_assets: true,
            max_asset_bytes: METERED_MAX_ASSET_BYTES,
            prefer_lightweight: false,
        }
    }
}

impl SyncNetworkPolicy {
    pub fn metered_guard() -> Self {
        Self {
            allow_large_assets: false,
            max_asset_bytes: METERED_MAX_ASSET_BYTES,
            prefer_lightweight: true,
        }
    }
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LanPeerInfo {
    pub device_id: String,
    pub device_name: String,
    pub host: String,
    pub port: u16,
    pub cert_fingerprint: String,
    #[serde(default)]
    pub relay_available: bool,
    #[serde(default)]
    pub is_paired: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PairedPeer {
    pub device_id: String,
    pub device_name: String,
    pub cert_fingerprint: String,
    pub last_host: String,
    pub last_port: u16,
    pub paired_at_utc: i64,
    #[serde(default)]
    pub last_sync_utc: i64,
    #[serde(default = "default_true")]
    pub auto_sync: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LocalSyncPrefs {
    #[serde(default = "default_true")]
    pub lan_auto_start: bool,
    #[serde(default = "default_true")]
    pub auto_sync_on_capture: bool,
    #[serde(default = "default_true")]
    pub auto_sync_on_edit: bool,
    #[serde(default = "default_true")]
    pub auto_sync_webdav: bool,
    #[serde(default)]
    pub mirror_webdav_after_lan: bool,
}

impl Default for LocalSyncPrefs {
    fn default() -> Self {
        Self {
            lan_auto_start: true,
            auto_sync_on_capture: true,
            auto_sync_on_edit: true,
            auto_sync_webdav: true,
            mirror_webdav_after_lan: false,
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct LanBatchSyncReport {
    pub attempted_peers: u32,
    pub succeeded_peers: u32,
    pub total_sent_packets: u32,
    pub total_received_packets: u32,
    pub total_sent_assets: u32,
    pub total_received_assets: u32,
    pub synced_device_ids: Vec<String>,
    pub errors: Vec<String>,
}

/// Generates a 128-bit hex pairing token for `saltnote://pair` QR URIs.
pub fn new_pairing_token_hex() -> String {
    let seed = format!("{}:{}", new_ulid(), new_ulid());
    sha256_hex(seed.as_bytes())[..32].to_string()
}

/// Generates a 6-digit pairing PIN derived from two CSPRNG-backed ULIDs.
pub fn new_pairing_pin_6() -> String {
    let seed = format!("{}:{}", new_ulid(), new_ulid());
    let digest = Sha256::digest(seed.as_bytes());
    let val = u32::from_be_bytes([digest[0], digest[1], digest[2], digest[3]]);
    format!("{:06}", val % 1_000_000)
}

// ============================================================================
// FSRS & Search Models
// ============================================================================

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FlashCard {
    pub card_id: String,
    pub page_id: String,
    pub anchor_halo_id: Option<String>,
    pub front: String,
    pub back: String,
    pub created_at_utc: i64,
    pub archived: bool,
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub card_kind: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub hint_text: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub misconception_note: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[repr(u8)]
pub enum ReviewRating {
    Again = 1,
    Hard = 2,
    Good = 3,
    Easy = 4,
}

impl ReviewRating {
    pub fn from_u8(v: u8) -> SaltResult<Self> {
        match v {
            1 => Ok(Self::Again),
            2 => Ok(Self::Hard),
            3 => Ok(Self::Good),
            4 => Ok(Self::Easy),
            _ => Err(SaltError::InvalidInput(format!(
                "Invalid FSRS rating {v}, expected 1..=4"
            ))),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReviewLog {
    pub log_id: String,
    pub card_id: String,
    pub rating: ReviewRating,
    pub reviewed_at_utc: i64,
    pub duration_ms: u32,
    pub device_id: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub operation_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct FsrsCardState {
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
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct SearchHit {
    pub page_id: String,
    pub title: String,
    pub snippet: String,
    pub score: f64,
    pub is_private: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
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
    #[serde(default)]
    pub material_id: Option<String>,
    #[serde(default)]
    pub material_source_ref_id: Option<String>,
    #[serde(default)]
    pub material_page_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MicroSessionPlan {
    pub session_id: String,
    pub budget_seconds: u32,
    pub estimated_seconds: u32,
    pub cards: Vec<ReviewCardView>,
    pub total_due_count: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct GroundingChunk {
    pub chunk_id: String,
    pub page_id: String,
    pub doc_id: String,
    pub title: String,
    pub heading: String,
    pub excerpt: String,
    pub score: f64,
    pub is_private: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RelatedNoteSpark {
    pub page_id: String,
    pub title: String,
    pub reason: String,
    pub shared_tags: Vec<String>,
    pub due_card_count: u32,
    pub score: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct InboxPageSuggestion {
    pub page_id: String,
    pub title: String,
    pub reason: String,
    pub score: f64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct FeynmanEvaluation {
    pub mastery_score: u8,
    pub suggested_rating: u8,
    pub strengths: Vec<String>,
    pub gaps: Vec<String>,
    pub coach_feedback_markdown: String,
    pub mnemonic_hook: Option<String>,
    #[serde(default)]
    pub citations: Vec<HaloCitation>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TransferQuizItem {
    #[serde(alias = "question")]
    pub question_markdown: String,
    #[serde(alias = "hint")]
    pub hint_markdown: String,
    #[serde(alias = "answer")]
    pub answer_markdown: String,
    pub key_concept: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct LeechSplitProposal {
    pub diagnosis: String,
    pub mnemonic: String,
    pub replacement_cards: Vec<FlashcardDraft>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct TopicMasteryStat {
    pub key: String,
    pub label: String,
    pub is_tag: bool,
    pub page_id: Option<String>,
    pub card_count: u32,
    pub due_count: u32,
    pub leech_count: u32,
    pub critical_count: u32,
    pub avg_retrievability: f64,
    pub avg_difficulty: f64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct LearningInsightsSummary {
    pub total_cards: u32,
    pub due_count: u32,
    pub leech_count: u32,
    pub critical_rescue_count: u32,
    pub reviewed_last_7d: u32,
    pub avg_retrievability: f64,
    pub weakest_pages: Vec<TopicMasteryStat>,
    pub weakest_tags: Vec<TopicMasteryStat>,
    pub leech_cards: Vec<ReviewCardView>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct EmbeddingSyncReport {
    pub indexed_chunks: u32,
    pub skipped_chunks: u32,
    pub failed_chunks: u32,
    pub model_id: String,
}

pub fn extract_verified_citations(markdown: &str, allowed: &[HaloCitation]) -> Vec<HaloCitation> {
    let mut citations = Vec::new();
    let mut seen = std::collections::HashSet::new();
    let mut rest = markdown;
    while let Some((_, candidate)) = rest.split_once("[[") {
        let Some((reference, tail)) = candidate.split_once("]]") else {
            break;
        };
        rest = tail;
        let reference = reference.rsplit("[[").next().unwrap_or(reference);
        let page_id = reference.split('|').next().unwrap_or("").trim();
        if let Some(citation) = allowed.iter().find(|c| c.page_id == page_id) {
            if seen.insert(page_id) {
                citations.push(citation.clone());
            }
        }
    }
    citations
}

fn parse_learning_json<T: serde::de::DeserializeOwned>(raw: &str) -> Option<T> {
    let raw = raw.trim();
    if let Ok(parsed) = serde_json::from_str(raw) {
        return Some(parsed);
    }
    let (_, fenced) = raw.split_once("```")?;
    let (language, content) = fenced.split_once('\n')?;
    if !language.trim().is_empty() && !language.trim().eq_ignore_ascii_case("json") {
        return None;
    }
    serde_json::from_str(content.split_once("```")?.0.trim()).ok()
}

pub fn parse_feynman_evaluation(
    raw: &str,
    allowed_citations: &[HaloCitation],
) -> FeynmanEvaluation {
    #[derive(Deserialize)]
    struct RawEvaluation {
        mastery_score: Option<i64>,
        suggested_rating: Option<i64>,
        #[serde(default)]
        strengths: Vec<String>,
        #[serde(default)]
        gaps: Vec<String>,
        coach_feedback_markdown: String,
        mnemonic_hook: Option<String>,
    }

    if let Some(parsed) = parse_learning_json::<RawEvaluation>(raw) {
        let mastery_score = parsed.mastery_score.unwrap_or_default().clamp(0, 100) as u8;
        let suggested_rating = parsed.suggested_rating.map_or_else(
            || match parsed.mastery_score.map(|_| mastery_score) {
                Some(0..=39) => 1,
                Some(65..=89) => 3,
                Some(90..=100) => 4,
                _ => 2,
            },
            |rating| rating.clamp(1, 4) as u8,
        );
        let citations =
            extract_verified_citations(&parsed.coach_feedback_markdown, allowed_citations);
        FeynmanEvaluation {
            mastery_score,
            suggested_rating,
            strengths: parsed.strengths,
            gaps: parsed.gaps,
            coach_feedback_markdown: parsed.coach_feedback_markdown,
            mnemonic_hook: parsed.mnemonic_hook,
            citations,
        }
    } else {
        FeynmanEvaluation {
            mastery_score: 0,
            suggested_rating: 2,
            strengths: Vec::new(),
            gaps: Vec::new(),
            coach_feedback_markdown: raw.trim().into(),
            mnemonic_hook: None,
            citations: extract_verified_citations(raw, allowed_citations),
        }
    }
}

pub fn parse_transfer_quiz(raw: &str) -> Option<TransferQuizItem> {
    let quiz: TransferQuizItem = parse_learning_json(raw)?;
    [
        &quiz.question_markdown,
        &quiz.hint_markdown,
        &quiz.answer_markdown,
        &quiz.key_concept,
    ]
    .iter()
    .all(|field| !field.trim().is_empty())
    .then_some(quiz)
}

pub fn parse_leech_split_proposal(raw: &str) -> Option<LeechSplitProposal> {
    let mut proposal: LeechSplitProposal = parse_learning_json(raw)?;
    proposal
        .replacement_cards
        .retain(|c| !c.front.trim().is_empty() && !c.back.trim().is_empty());
    proposal.replacement_cards.truncate(3);
    (!proposal.replacement_cards.is_empty()).then_some(proposal)
}

// Reuse the shared JSON dependency when persisting tag metadata in the local index.
pub fn encode_page_tags(tags: &[String]) -> SaltResult<String> {
    serde_json::to_string(tags).map_err(|e| SaltError::InvalidInput(e.to_string()))
}

pub fn decode_page_tags(json: &str) -> SaltResult<Vec<String>> {
    serde_json::from_str(json).map_err(|e| SaltError::InvalidInput(e.to_string()))
}

// ============================================================================
// Salt Inbox (盐池) Models (v0.2-alpha)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum InboxKind {
    QuickText,
    PhotoNote,
    VoiceMemo,
    WebClip,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum InboxState {
    Unprocessed,
    Archived,
    Deleted,
}

impl InboxState {
    pub fn as_str(self) -> &'static str {
        match self {
            InboxState::Unprocessed => "unprocessed",
            InboxState::Archived => "archived",
            InboxState::Deleted => "deleted",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum TranscriptStatus {
    NotApplicable,
    Pending,
    Processing,
    WaitingForLanRelay,
    Completed,
    Failed,
}

impl TranscriptStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            TranscriptStatus::NotApplicable => "not_applicable",
            TranscriptStatus::Pending => "pending",
            TranscriptStatus::Processing => "processing",
            TranscriptStatus::WaitingForLanRelay => "waiting_for_lan_relay",
            TranscriptStatus::Completed => "completed",
            TranscriptStatus::Failed => "failed",
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct InboxPayload {
    pub text_note: Option<String>,
    pub image_asset_hash: Option<String>,
    #[serde(default)]
    pub image_asset_rel_path: Option<String>,
    pub thumb_asset_hash: Option<String>,
    #[serde(default)]
    pub thumb_asset_rel_path: Option<String>,
    pub audio_asset_hash: Option<String>,
    #[serde(default)]
    pub audio_asset_rel_path: Option<String>,
    #[serde(default)]
    pub audio_duration_ms: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct InboxAiEnrichment {
    pub transcript_status: TranscriptStatus,
    pub transcript_text: Option<String>,
    #[serde(default)]
    pub summary_text: Option<String>,
    #[serde(default)]
    pub auto_tags: Vec<String>,
}

impl Default for InboxAiEnrichment {
    fn default() -> Self {
        Self {
            transcript_status: TranscriptStatus::NotApplicable,
            transcript_text: None,
            summary_text: None,
            auto_tags: Vec::new(),
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct InboxConsumption {
    pub consumed_page_id: Option<String>,
    pub consumed_block_id: Option<String>,
    pub consumed_at_utc: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct InboxItem {
    pub inbox_id: String,
    pub kind: InboxKind,
    pub created_at_utc: i64,
    pub source_device_id: String,
    pub is_private: bool,
    pub state: InboxState,
    pub payload: InboxPayload,
    #[serde(default)]
    pub ai_enrichment: InboxAiEnrichment,
    #[serde(default)]
    pub consumption: InboxConsumption,
}

pub fn content_addressed_asset_rel_path(bytes: &[u8], ext: &str) -> (String, String) {
    let full_hash = sha256_hex(bytes);
    let bucket = &full_hash[..2];
    let short_name = &full_hash[..16];
    let clean_ext: String = extension_chars(ext).collect();
    let final_ext = if clean_ext.is_empty() {
        "bin".to_string()
    } else {
        clean_ext
    };
    let rel_path = format!("assets/{bucket}/{short_name}.{final_ext}");
    (full_hash, rel_path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn material_kind_classifies_common_extensions() {
        for (ext, kind) in [
            ("ppt", MaterialKind::Ppt),
            (" .PPTX ", MaterialKind::Ppt),
            ("doc", MaterialKind::Docx),
            ("docx", MaterialKind::Docx),
            ("xls", MaterialKind::Xlsx),
            ("xlsx", MaterialKind::Xlsx),
            ("csv", MaterialKind::Xlsx),
            ("pdf", MaterialKind::Pdf),
            ("webp", MaterialKind::Image),
            ("flac", MaterialKind::Audio),
            ("7z", MaterialKind::Archive),
            ("bin", MaterialKind::Other),
            ("p-d-f", MaterialKind::Other),
        ] {
            assert_eq!(MaterialKind::from_extension(ext), kind);
            assert_eq!(serde_json::to_value(kind).unwrap(), kind.as_str());
        }
        assert_eq!(
            mime_type_for_extension(".PPTX"),
            "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        );
        assert_eq!(mime_type_for_extension("csv"), "text/csv");
        assert_eq!(mime_type_for_extension("bin"), "application/octet-stream");
    }

    #[test]
    fn material_extension_is_safe_and_bounded() {
        assert_eq!(sanitize_material_ext(" ..P/é-D_F \t"), "pdf");
        assert_eq!(sanitize_material_ext(" ..A1B2C3D4E5F6G7 "), "a1b2c3d4e5f6");
        assert_eq!(sanitize_material_ext(" .. /é "), "bin");
    }

    #[test]
    fn legacy_ui_preferences_default_missing_material_and_editor_settings() {
        let prefs: LocalUiPrefs =
            serde_json::from_str(r#"{"recent_custom_colors_argb":[4278190080]}"#).unwrap();
        assert_eq!(prefs.recent_custom_colors_argb, [0xFF000000]);
        assert_eq!(
            prefs,
            LocalUiPrefs {
                recent_custom_colors_argb: vec![0xFF000000],
                ..LocalUiPrefs::default()
            }
        );
        assert!(prefs.editor_auto_pair_delimiters);
        assert_eq!(
            prefs.default_material_storage_mode,
            MaterialStorageMode::LocalLink
        );
        assert!(!prefs.default_stylus_only_mode);
        assert_eq!(prefs.default_document_layout, "split");
    }

    #[test]
    fn legacy_learning_records_deserialize_with_defaults() {
        let halo: HaloAnnotation = serde_json::from_value(serde_json::json!({
            "halo_id": "h1", "page_id": "p1", "preset_id": "builtin.amber_expand",
            "context_excerpt": "note", "response_markdown": "reply", "collapsed": false,
            "fused": false, "created_at_utc": 1,
        }))
        .unwrap();
        assert!(halo.thread.is_empty() && halo.citations.is_empty());
        let card: FlashCard = serde_json::from_value(serde_json::json!({
            "card_id": "c1", "page_id": "p1", "front": "Q", "back": "A",
            "created_at_utc": 1, "archived": false,
        }))
        .unwrap();
        assert!(card.card_kind.is_empty());
        assert_eq!((card.hint_text, card.misconception_note), (None, None));
        let config: RouterConfig = serde_json::from_value(serde_json::json!({
            "default_text_provider": "text", "default_vision_provider": "vision", "providers": [],
        }))
        .unwrap();
        assert!(config.vault_grounding_enabled);
        assert!(config.default_embedding_provider.is_empty() && config.embedding_model.is_empty());
        assert!(RouterConfig::default().vault_grounding_enabled);

        let turn: HaloTurn = serde_json::from_value(serde_json::json!({
            "turn_id": "t1", "role": "assistant", "content": "Think again", "created_at_utc": 1,
        }))
        .unwrap();
        assert_eq!(turn.hint_level, 0);
        assert!(turn.citations.is_empty());
    }

    #[test]
    fn emerald_brush_uses_socratic_tutor_preset() {
        assert!(BrushKind::HaloEmerald.is_halo());
        assert_eq!(
            serde_json::to_value(BrushKind::HaloEmerald).unwrap(),
            "halo_emerald"
        );
        let presets = default_halo_presets();
        let preset = presets
            .iter()
            .find(|preset| {
                Some(preset.preset_id.as_str()) == BrushKind::HaloEmerald.halo_preset_id()
            })
            .unwrap();
        assert_eq!(preset.output_mode, HaloOutputMode::SocraticTutor);
        assert_eq!(preset.color_argb, 0xFF2A9D8F);
        assert_eq!(preset.color_hex, "#2A9D8F");
        assert_eq!(preset.vision_policy, VisionPolicy::TextShortCircuitIfClean);
    }

    #[test]
    fn citations_use_vault_metadata_and_first_mention_order() {
        let allowed: Vec<_> = ["p1", "p2"]
            .into_iter()
            .map(|id| HaloCitation {
                page_id: id.into(),
                title: format!("Vault {id}"),
                heading: "Definition".into(),
                excerpt: "Note".into(),
            })
            .collect();
        let markdown = "[[fake_id|X]] [[p2|Invented title]] [[p1]] [[p2]]";
        assert_eq!(
            extract_verified_citations(markdown, &allowed),
            vec![allowed[1].clone(), allowed[0].clone()]
        );

        let raw = r#"```json
        {"mastery_score":110,"suggested_rating":0,"strengths":["Definition"],"gaps":["Example"],
         "coach_feedback_markdown":"Review [[p1|X]] and [[fake_id]].","mnemonic_hook":"Cue"}
        ```"#;
        let evaluation = parse_feynman_evaluation(raw, &allowed);
        assert_eq!(
            (evaluation.mastery_score, evaluation.suggested_rating),
            (100, 1)
        );
        assert_eq!(evaluation.citations, vec![allowed[0].clone()]);
        assert_eq!(evaluation.mnemonic_hook.as_deref(), Some("Cue"));
        let implicit = parse_feynman_evaluation(
            r#"{"mastery_score":85,"coach_feedback_markdown":"Good"}"#,
            &[],
        );
        assert_eq!(implicit.suggested_rating, 3);
        let fallback = parse_feynman_evaluation(markdown, &allowed);
        assert_eq!(fallback.suggested_rating, 2);
        assert_eq!(fallback.coach_feedback_markdown, markdown);
        assert_eq!(fallback.citations.len(), 2);
    }

    #[test]
    fn learning_parsers_validate_quiz_and_split_drafts() {
        let quiz = parse_transfer_quiz("```json\n{\"question\":\"New scenario?\",\"hint\":\"Recall the definition\",\"answer\":\"Apply the definition\",\"key_concept\":\"Transfer\"}\n```").unwrap();
        assert_eq!(quiz.question_markdown, "New scenario?");
        assert!(parse_transfer_quiz(
            r#"{"question":"","hint":"H","answer":"A","key_concept":"C"}"#
        )
        .is_none());
        let proposal = parse_leech_split_proposal(
            r#"{"diagnosis":"Compound prompt","mnemonic":"One step",
            "replacement_cards":[{"front":" ","back":"Empty"},{"front":"Q1","back":"A1"},
            {"front":"Q2","back":"A2"},{"front":"Q3","back":"A3"},{"front":"Q4","back":"A4"}]}"#,
        )
        .unwrap();
        assert_eq!(proposal.replacement_cards.len(), 3);
        assert_eq!(proposal.replacement_cards[0].front, "Q1");
        assert!(parse_leech_split_proposal(
            r#"{"diagnosis":"D","mnemonic":"M","replacement_cards":[]}"#
        )
        .is_none());
    }

    #[test]
    fn raw_stroke_binary_roundtrip_16_bytes() {
        let pts = vec![
            RawStrokePoint {
                x: 10.5,
                y: 20.25,
                pressure: 0.75,
                dt_ms: 4,
            },
            RawStrokePoint {
                x: 11.0,
                y: 22.0,
                pressure: 0.9,
                dt_ms: 8,
            },
        ];
        let encoded = encode_raw_points_le(&pts);
        assert_eq!(encoded.len(), 32);
        let decoded = decode_raw_points_le(&encoded).unwrap();
        assert_eq!(decoded, pts);
    }

    #[test]
    fn privacy_endpoint_detection() {
        assert!(is_local_or_rfc1918_endpoint("http://127.0.0.1:11434/v1"));
        assert!(is_local_or_rfc1918_endpoint("http://localhost:11434/v1"));
        assert!(is_local_or_rfc1918_endpoint("http://192.168.1.50:11434/v1"));
        assert!(is_local_or_rfc1918_endpoint("http://10.0.0.8:8080/v1"));
        assert!(is_local_or_rfc1918_endpoint("http://172.16.5.2:11434/v1"));
        assert!(!is_local_or_rfc1918_endpoint("https://api.openai.com/v1"));
        assert!(!is_local_or_rfc1918_endpoint(
            "https://generativelanguage.googleapis.com"
        ));
    }

    #[test]
    fn redact_sensitive_headers_and_keys() {
        let log = "POST /v1/chat\nAuthorization: Bearer sk-live123456\nx-api-key: AIzaSyTestKey999\nbody ok";
        let redacted = redact_sensitive_text(log);
        assert!(!redacted.contains("sk-live123456"));
        assert!(!redacted.contains("AIzaSyTestKey999"));
        assert!(redacted.contains("Authorization: [REDACTED]"));
        assert!(redacted.contains("x-api-key: [REDACTED]"));
    }

    #[test]
    fn pairing_secrets_and_sync_prefs_defaults() {
        let token = new_pairing_token_hex();
        assert_eq!(token.len(), 32);
        assert!(token.chars().all(|c| c.is_ascii_hexdigit()));

        let pin = new_pairing_pin_6();
        assert_eq!(pin.len(), 6);
        assert!(pin.chars().all(|c| c.is_ascii_digit()));

        let prefs: LocalSyncPrefs = serde_json::from_str("{}").unwrap();
        assert!(prefs.lan_auto_start);
        assert!(prefs.auto_sync_on_capture);
        assert!(prefs.auto_sync_on_edit);
        assert!(prefs.auto_sync_webdav);
        assert!(!prefs.mirror_webdav_after_lan);
    }
}
