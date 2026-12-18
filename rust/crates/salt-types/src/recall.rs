use crate::{
    normalize_page_ranges, sanitize_material_links, sha256_hex, validate_study_id, PageRange,
    PdfAnchorInput, PdfInkStrokeDto, PdfInkStrokeInput, SaltError, SaltResult,
};
use serde::{Deserialize, Serialize};

pub const MAX_RECALL_PAGES: usize = 10;
pub const MAX_RECALL_FINDINGS: usize = 30;
pub const MAX_RECALL_STROKES: usize = 2000;
pub const MAX_RECALL_ANSWER_CHARS: usize = 24_000;
pub const MAX_RECALL_QUESTION_CHARS: usize = 400;
pub const MAX_RECALL_EXPLANATION_CHARS: usize = 2_000;
pub const MAX_RECALL_CORRECTION_CHARS: usize = 4_000;
pub const MAX_RECALL_DOC_CHARS: usize = 24_000;
pub const MAX_RECALL_CARDS: usize = 30;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RecallPhase {
    Answering,
    Revealed,
    Evaluating,
    Reviewing,
    Committing,
    Saved,
}

impl RecallPhase {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Answering => "answering",
            Self::Revealed => "revealed",
            Self::Evaluating => "evaluating",
            Self::Reviewing => "reviewing",
            Self::Committing => "committing",
            Self::Saved => "saved",
        }
    }

    pub fn from_str(s: &str) -> SaltResult<Self> {
        match s {
            "answering" => Ok(Self::Answering),
            "revealed" => Ok(Self::Revealed),
            "evaluating" => Ok(Self::Evaluating),
            "reviewing" => Ok(Self::Reviewing),
            "committing" => Ok(Self::Committing),
            "saved" => Ok(Self::Saved),
            _ => Err(SaltError::Database(format!("Unknown recall phase: {s}"))),
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RecallFindingKind {
    Recalled,
    Partial,
    Incorrect,
    Missing,
    Uncertain,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RecallFindingSource {
    Manual,
    AiAdopted,
    AiEdited,
}

impl Default for RecallFindingSource {
    fn default() -> Self {
        Self::Manual
    }
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct RecallScope {
    pub page_ranges: Vec<PageRange>,
    #[serde(default)]
    pub anchor_ref_ids: Vec<String>,
    #[serde(default)]
    pub pending_anchors: Vec<PdfAnchorInput>,
}

impl RecallScope {
    pub fn validated(mut self, page_count: Option<u32>) -> SaltResult<Self> {
        if self.page_ranges.is_empty() {
            return Err(SaltError::InvalidInput(
                "Select at least one page for Blank Recall".into(),
            ));
        }
        self.page_ranges = normalize_page_ranges(&self.page_ranges, page_count)?;
        let total_pages: usize = self
            .page_ranges
            .iter()
            .map(|r| (r.end_page - r.start_page) as usize + 1)
            .sum();
        if total_pages == 0 || total_pages > MAX_RECALL_PAGES {
            return Err(SaltError::PdfExtraction {
                code: crate::PdfErrorCode::InputLimitExceeded,
                message: format!("Blank Recall supports 1–{MAX_RECALL_PAGES} pages per attempt"),
            });
        }
        let mut seen_refs = std::collections::HashSet::new();
        self.anchor_ref_ids.retain(|id| seen_refs.insert(id.clone()));
        for id in &self.anchor_ref_ids {
            validate_study_id(id)?;
        }
        Ok(self)
    }

    pub fn page_indices(&self) -> Vec<u32> {
        let mut out = Vec::new();
        for range in &self.page_ranges {
            for p in range.start_page..=range.end_page {
                out.push(p);
            }
        }
        out.sort_unstable();
        out.dedup();
        out
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallCardDraft {
    pub front: String,
    pub back: String,
    #[serde(default = "default_true")]
    pub selected: bool,
    #[serde(default)]
    pub source_ref_ids: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub target_anchor: Option<PdfAnchorInput>,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallFinding {
    pub finding_id: String,
    pub kind: RecallFindingKind,
    #[serde(default)]
    pub source: RecallFindingSource,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evidence_page_index: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evidence_ref_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evidence_excerpt: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evidence_anchor: Option<PdfAnchorInput>,
    #[serde(default)]
    pub answer_parts: Vec<String>,
    #[serde(default)]
    pub explanation: String,
    #[serde(default)]
    pub correction: String,
    #[serde(default = "default_true")]
    pub accepted: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub card_draft: Option<RecallCardDraft>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct RecallReviewDraft {
    #[serde(default)]
    pub findings: Vec<RecallFinding>,
    #[serde(default)]
    pub save_correction_doc: bool,
    #[serde(default)]
    pub correction_doc_title: String,
    #[serde(default)]
    pub correction_doc_body: String,
    #[serde(default)]
    pub selected_cards: Vec<RecallCardDraft>,
    #[serde(default)]
    pub notes: String,
}

impl RecallReviewDraft {
    pub fn validate(&self) -> SaltResult<()> {
        if self.findings.len() > MAX_RECALL_FINDINGS {
            return Err(SaltError::InvalidInput(format!(
                "At most {MAX_RECALL_FINDINGS} findings are allowed"
            )));
        }
        let mut seen_ids = std::collections::HashSet::new();
        for f in &self.findings {
            validate_study_id(&f.finding_id)?;
            if !seen_ids.insert(f.finding_id.as_str()) {
                return Err(SaltError::InvalidInput("Duplicate finding ID".into()));
            }
            validate_recall_text(&f.explanation, MAX_RECALL_EXPLANATION_CHARS, false, true)?;
            validate_recall_text(&f.correction, MAX_RECALL_CORRECTION_CHARS, false, true)?;
            if let Some(card) = &f.card_draft {
                if card.selected {
                    validate_recall_text(&card.front, 2_000, true, true)?;
                    validate_recall_text(&card.back, 4_000, true, true)?;
                }
            }
        }
        if self.selected_cards.len() > MAX_RECALL_CARDS {
            return Err(SaltError::InvalidInput(format!(
                "At most {MAX_RECALL_CARDS} cards can be committed per recall"
            )));
        }
        for card in &self.selected_cards {
            if card.selected {
                validate_recall_text(&card.front, 2_000, true, true)?;
                validate_recall_text(&card.back, 4_000, true, true)?;
            }
        }
        if self.save_correction_doc {
            validate_recall_text(&self.correction_doc_title, 160, true, false)?;
            validate_recall_text(&self.correction_doc_body, MAX_RECALL_DOC_CHARS, true, true)?;
        }
        validate_recall_text(&self.notes, MAX_RECALL_CORRECTION_CHARS, false, true)?;
        Ok(())
    }

    pub fn sanitize_links(&mut self) {
        for f in &mut self.findings {
            sanitize_material_links(&mut f.explanation);
            sanitize_material_links(&mut f.correction);
            if let Some(card) = &mut f.card_draft {
                sanitize_material_links(&mut card.front);
                sanitize_material_links(&mut card.back);
            }
        }
        for card in &mut self.selected_cards {
            sanitize_material_links(&mut card.front);
            sanitize_material_links(&mut card.back);
        }
        sanitize_material_links(&mut self.correction_doc_title);
        sanitize_material_links(&mut self.correction_doc_body);
        sanitize_material_links(&mut self.notes);
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallEvaluationOutput {
    pub request_id: String,
    pub answer_hash: String,
    pub provider_id: String,
    pub model_name: String,
    pub findings: Vec<RecallFinding>,
    pub generated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecallCommitReceipt {
    pub attempt_id: String,
    pub content_fingerprint: String,
    pub page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub doc_id: Option<String>,
    pub card_ids: Vec<String>,
    pub source_ref_ids: Vec<String>,
    pub committed_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallRecord {
    pub attempt_id: String,
    pub owner_page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub scope: RecallScope,
    pub question: String,
    pub answer_text: String,
    pub answer_hash: String,
    pub assisted: bool,
    pub elapsed_ms: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub previous_attempt_id: Option<String>,
    pub accepted_findings: Vec<RecallFinding>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub doc_id: Option<String>,
    #[serde(default)]
    pub card_ids: Vec<String>,
    #[serde(default)]
    pub source_ref_ids: Vec<String>,
    pub stroke_count: u32,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallAttemptSummary {
    pub attempt_id: String,
    pub owner_page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub scope: RecallScope,
    pub question: String,
    pub phase: RecallPhase,
    pub revision: u32,
    pub assisted: bool,
    pub elapsed_ms: u64,
    pub is_saved_in_vault: bool,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub previous_attempt_id: Option<String>,
    pub finding_count: u32,
    pub missing_count: u32,
    pub card_count: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub doc_id: Option<String>,
    pub stroke_count: u32,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallAttempt {
    pub attempt_id: String,
    pub owner_page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub source_is_private: bool,
    pub scope: RecallScope,
    pub question: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub timer_seconds: Option<u32>,
    pub phase: RecallPhase,
    pub revision: u32,
    pub answer_text: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub answer_hash: Option<String>,
    pub assisted: bool,
    pub elapsed_ms: u64,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub previous_attempt_id: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub evaluation: Option<RecallEvaluationOutput>,
    pub review: RecallReviewDraft,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub receipt: Option<RecallCommitReceipt>,
    #[serde(default)]
    pub strokes: Vec<PdfInkStrokeDto>,
    #[serde(default)]
    pub pending_verify_commit: bool,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct StartRecallRequest {
    pub session_id: String,
    pub scope: RecallScope,
    #[serde(default)]
    pub question: String,
    #[serde(default)]
    pub timer_seconds: Option<u32>,
    #[serde(default)]
    pub previous_attempt_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct SaveRecallAnswerRequest {
    pub expected_revision: u32,
    #[serde(default)]
    pub answer_text: Option<String>,
    #[serde(default)]
    pub elapsed_ms: Option<u64>,
    #[serde(default)]
    pub assisted: Option<bool>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AppendRecallInkRequest {
    pub expected_revision: u32,
    pub strokes: Vec<PdfInkStrokeInput>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct EraseRecallInkRequest {
    pub expected_revision: u32,
    #[serde(default)]
    pub stroke_ids: Vec<String>,
    #[serde(default)]
    pub x: Option<f32>,
    #[serde(default)]
    pub y: Option<f32>,
    #[serde(default)]
    pub radius: Option<f32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RevealRecallRequest {
    pub expected_revision: u32,
    pub elapsed_ms: u64,
    #[serde(default)]
    pub blank_acknowledged: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct UpdateRecallReviewRequest {
    pub expected_revision: u32,
    pub review: RecallReviewDraft,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CommitRecallReviewRequest {
    pub expected_revision: u32,
    #[serde(default)]
    pub recheck_staged_path: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallCommitResult {
    pub receipt: RecallCommitReceipt,
    pub record: RecallRecord,
    pub index_refresh_pending: bool,
    pub index_refresh_error: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ListRecallsRequest {
    pub material_id: String,
    #[serde(default)]
    pub source_hash: Option<String>,
    #[serde(default = "default_true")]
    pub include_drafts: bool,
    #[serde(default = "default_true")]
    pub include_saved: bool,
    #[serde(default)]
    pub cursor: Option<String>,
    #[serde(default)]
    pub limit: Option<u32>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct ListRecallsResult {
    pub items: Vec<RecallAttemptSummary>,
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecallSimilarCardHint {
    pub card_id: String,
    pub page_id: String,
    pub front: String,
    pub page_index: u32,
}

// ============================================================================
// M6 AI Recall Evaluation Manifest & Protocol DTOs (shared in salt-types)
// ============================================================================

pub const MAX_RECALL_AI_PARAGRAPHS: usize = 40;
pub const MAX_RECALL_AI_TEXT_CHARS: usize = 24_000;
pub const MAX_RECALL_AI_IMAGES: usize = 4;
pub const MAX_RECALL_AI_IMAGE_BYTES: usize = 6 * 1024 * 1024;

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecallEvidenceParagraphInput {
    pub evidence_id: String,
    pub page_index: u32,
    pub paragraph_id: String,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct RecallSourceCropInput {
    pub evidence_id: String,
    pub page_index: u32,
    pub rect: crate::NormalizedRect,
    pub width_px: u32,
    pub height_px: u32,
    pub mime_type: String,
    pub image_base64: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PrepareRecallEvaluationRequest {
    pub attempt_id: String,
    pub session_id: String,
    pub provider_id: String,
    #[serde(default)]
    pub evidence_paragraphs: Vec<RecallEvidenceParagraphInput>,
    #[serde(default)]
    pub source_crops: Vec<RecallSourceCropInput>,
    #[serde(default)]
    pub output_language_hint: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecallPreviewImageItem {
    pub part_id: String,
    pub is_answer_slice: bool,
    pub page_index: Option<u32>,
    pub width_px: u32,
    pub height_px: u32,
    pub byte_len: u32,
    pub mime_type: String,
    pub image_base64: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct RecallEvaluationManifest {
    pub preview_token: String,
    pub attempt_id: String,
    pub answer_hash: String,
    pub provider_id: String,
    pub provider_display_name: String,
    pub model_id: String,
    pub requires_vision: bool,
    pub effective_is_private: bool,
    pub page_indices: Vec<u32>,
    pub paragraph_count: u32,
    pub total_text_chars: u32,
    pub total_image_count: u32,
    pub total_image_bytes: u32,
    pub answer_text_preview: String,
    pub preview_images: Vec<RecallPreviewImageItem>,
    pub evidence_ids: Vec<String>,
    pub answer_part_ids: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExecuteRecallEvaluationRequest {
    pub attempt_id: String,
    pub request_id: String,
    pub preview_token: String,
}

pub fn validate_recall_text(
    value: &str,
    max_chars: usize,
    required: bool,
    multiline: bool,
) -> SaltResult<()> {
    if (required && value.trim().is_empty())
        || value.chars().count() > max_chars
        || value
            .chars()
            .any(|ch| ch.is_control() && !(multiline && matches!(ch, '\n' | '\r' | '\t')))
    {
        return Err(SaltError::InvalidInput(format!(
            "Recall text must contain valid characters (max {max_chars})"
        )));
    }
    Ok(())
}

pub fn compute_recall_answer_hash(
    scope: &RecallScope,
    answer_text: &str,
    active_strokes: &[PdfInkStrokeDto],
) -> String {
    let payload = serde_json::json!({
        "ranges": scope.page_ranges,
        "refs": scope.anchor_ref_ids,
        "text": answer_text,
        "strokes": active_strokes.iter().map(|s| {
            serde_json::json!({
                "id": s.stroke_id,
                "c": s.color_argb,
                "w": (s.base_width * 100.0).round() as i32,
                "pts": s.points.iter().map(|p| {
                    ((p.x * 16.0).round() as i32, (p.y * 16.0).round() as i32)
                }).collect::<Vec<_>>()
            })
        }).collect::<Vec<_>>(),
    });
    sha256_hex(payload.to_string().as_bytes())
}

pub fn compute_recall_commit_fingerprint(
    attempt_id: &str,
    material_id: &str,
    source_hash: &str,
    answer_hash: &str,
    review: &RecallReviewDraft,
) -> SaltResult<String> {
    let payload = serde_json::json!({
        "attempt_id": attempt_id,
        "material_id": material_id,
        "source_hash": source_hash,
        "answer_hash": answer_hash,
        "review": review,
    });
    Ok(sha256_hex(payload.to_string().as_bytes()))
}
