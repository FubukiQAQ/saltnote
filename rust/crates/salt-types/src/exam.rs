use crate::{
    sanitize_material_links, sha256_hex, validate_study_id, PdfInkStrokeDto, SaltError,
    SaltResult, StudyGoalScope,
};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};

pub const MAX_EXAM_ITEMS: usize = 50;
pub const MAX_EXAM_TIME_LIMIT_S: u32 = 180 * 60;
pub const POINTS_SCALE_MILLI: u32 = 1_000;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExamMode {
    #[default]
    QuickQuiz,
    TimedMock,
    MistakeRetry,
    Custom,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExamPhase {
    #[default]
    Draft,
    Ready,
    Answering,
    Submitted,
    Reviewing,
    Evaluating,
    Committing,
    Saved,
}

impl ExamPhase {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Draft => "draft",
            Self::Ready => "ready",
            Self::Answering => "answering",
            Self::Submitted => "submitted",
            Self::Reviewing => "reviewing",
            Self::Evaluating => "evaluating",
            Self::Committing => "committing",
            Self::Saved => "saved",
        }
    }

    pub fn from_str_safe(s: &str) -> Self {
        match s {
            "ready" => Self::Ready,
            "answering" => Self::Answering,
            "submitted" => Self::Submitted,
            "reviewing" => Self::Reviewing,
            "evaluating" => Self::Evaluating,
            "committing" => Self::Committing,
            "saved" => Self::Saved,
            _ => Self::Draft,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExamItemType {
    SingleChoice,
    MultipleChoice,
    FillBlank,
    ShortAnswer,
    Comprehensive,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamOption {
    /// Stable option ID (never display index).
    pub id: String,
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamRubricPoint {
    pub point_id: String,
    pub description: String,
    /// Scaled integer points (`1000 == 1.0` point).
    pub max_points_milli: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct ExamFillBlankConfig {
    pub case_sensitive: bool,
    pub ignore_whitespace: bool,
    pub numeric_tolerance_milli: Option<u32>,
    pub unit_aliases: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamEvidence {
    pub evidence_id: String,
    pub owner_page_id: String,
    #[serde(default)]
    pub material_id: Option<String>,
    #[serde(default)]
    pub source_hash: Option<String>,
    #[serde(default)]
    pub page_index: Option<u32>,
    #[serde(default)]
    pub ref_id: Option<String>,
    #[serde(default)]
    pub doc_id: Option<String>,
    #[serde(default)]
    pub card_id: Option<String>,
    #[serde(default)]
    pub excerpt: Option<String>,
    pub content_hash: String,
    #[serde(default)]
    pub captured_private: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamItemOrigin {
    pub source_kind: String,
    pub source_id: String,
    #[serde(default)]
    pub parent_item_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamItem {
    pub item_id: String,
    #[serde(rename = "type")]
    pub item_type: ExamItemType,
    pub prompt: String,
    #[serde(default)]
    pub options: Vec<ExamOption>,
    /// Scaled integer points (`1000 == 1.0` point).
    pub max_points_milli: u32,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default)]
    pub origin: Option<ExamItemOrigin>,
    #[serde(default)]
    pub fill_blank_config: Option<ExamFillBlankConfig>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamKey {
    pub item_id: String,
    #[serde(default)]
    pub accepted_answers: Vec<String>,
    #[serde(default)]
    pub correct_option_ids: Vec<String>,
    #[serde(default)]
    pub rubric: Vec<ExamRubricPoint>,
    #[serde(default)]
    pub explanation: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamPaper {
    pub paper_id: String,
    #[serde(default = "default_one_u64")]
    pub revision: u64,
    pub title: String,
    #[serde(default)]
    pub source_scope_json: String,
    #[serde(default)]
    pub seed: u64,
    #[serde(default)]
    pub time_limit_s: Option<u32>,
    #[serde(default)]
    pub items: Vec<ExamItem>,
    #[serde(default)]
    pub keys: Vec<ExamKey>,
    #[serde(default)]
    pub evidences: Vec<ExamEvidence>,
    #[serde(default)]
    pub reusable: bool,
    #[serde(default)]
    pub created_at_utc: i64,
    #[serde(default)]
    pub updated_at_utc: i64,
}

fn default_one_u64() -> u64 {
    1
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamPaperBuildRecipe {
    #[serde(default)]
    pub mode: ExamMode,
    pub title: String,
    #[serde(default = "default_quick_count")]
    pub item_count: u32,
    #[serde(default)]
    pub time_limit_s: Option<u32>,
    #[serde(default)]
    pub type_weights: BTreeMap<String, u32>,
    #[serde(default)]
    pub scopes: Vec<StudyGoalScope>,
    #[serde(default)]
    pub mistake_ids: Vec<String>,
    #[serde(default)]
    pub include_variants: bool,
}

fn default_quick_count() -> u32 {
    5
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamPaperBuildResult {
    pub paper: ExamPaper,
    pub available_source_count: u32,
    pub requested_count: u32,
    #[serde(default)]
    pub shortfall_reason: Option<String>,
    #[serde(default)]
    pub merged_duplicate_stems: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAnswer {
    pub attempt_id: String,
    pub item_id: String,
    #[serde(default)]
    pub selected_ids: Vec<String>,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub ink_ids: Vec<String>,
    #[serde(default)]
    pub flagged: bool,
    #[serde(default)]
    pub revision: u64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct ExamAnswerPatch {
    pub selected_ids: Option<Vec<String>>,
    pub text: Option<String>,
    pub add_strokes: Vec<PdfInkStrokeDto>,
    pub remove_stroke_ids: Vec<String>,
    pub flagged: Option<bool>,
    pub used_hint: Option<bool>,
    pub elapsed_ms_delta: Option<u64>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RubricMarkStatus {
    Covered,
    Partial,
    Missing,
    Unreadable,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamRubricMark {
    pub point_id: String,
    pub status: RubricMarkStatus,
    pub awarded_points_milli: u32,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default)]
    pub note: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExamGraderKind {
    #[default]
    AutoObjective,
    SelfEval,
    AiSuggested,
    ManualAdjusted,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamGrade {
    pub item_id: String,
    #[serde(default)]
    pub auto_points_milli: Option<u32>,
    #[serde(default)]
    pub awarded_points_milli: Option<u32>,
    #[serde(default)]
    pub rubric_marks: Vec<ExamRubricMark>,
    #[serde(default)]
    pub grader: ExamGraderKind,
    #[serde(default)]
    pub accepted: bool,
    #[serde(default)]
    pub voided: bool,
    #[serde(default)]
    pub void_reason: Option<String>,
    #[serde(default)]
    pub reason: String,
    #[serde(default)]
    pub ai_suggested_points_milli: Option<u32>,
    #[serde(default)]
    pub ai_reason: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamScoreSummary {
    pub confirmed_points_milli: u32,
    pub pending_points_milli: u32,
    pub effective_max_points_milli: u32,
    pub voided_item_count: u32,
    pub pending_item_count: u32,
    pub valid_item_count: u32,
    /// Percentage times 100 (e.g. `6500` == `65.00%`). `None` if pending or zero valid items.
    #[serde(default)]
    pub percentage_x100: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAttempt {
    pub attempt_id: String,
    pub paper_id: String,
    pub paper_version: u64,
    pub destination_page_id: String,
    #[serde(default)]
    pub goal_ids: Vec<String>,
    #[serde(default)]
    pub task_instance_id: Option<String>,
    #[serde(default)]
    pub forked_from: Option<String>,
    pub mode: ExamMode,
    pub phase: ExamPhase,
    pub revision: u64,
    pub started_at_utc: i64,
    #[serde(default)]
    pub deadline_utc: Option<i64>,
    #[serde(default)]
    pub elapsed_ms: u64,
    #[serde(default)]
    pub paused_at_utc: Option<i64>,
    #[serde(default)]
    pub active_item_id: Option<String>,
    #[serde(default)]
    pub assisted: bool,
    #[serde(default)]
    pub answer_fingerprint: Option<String>,
    #[serde(default)]
    pub submitted_at_utc: Option<i64>,
    #[serde(default)]
    pub updated_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamItemProgress {
    pub item_id: String,
    pub answered: bool,
    pub flagged: bool,
    pub stroke_count: u32,
}

/// Strictly closed-book answering view: NEVER contains `ExamKey`, answers, or explanations.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExamAnsweringView {
    pub attempt: ExamAttempt,
    pub paper_title: String,
    pub time_limit_s: Option<u32>,
    pub items: Vec<ExamItem>,
    pub current_answer: Option<ExamAnswer>,
    pub current_strokes: Vec<PdfInkStrokeDto>,
    pub item_progress: Vec<ExamItemProgress>,
    pub remaining_ms: Option<u64>,
    pub unanswered_count: u32,
    pub flagged_count: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MistakeReason {
    #[default]
    ConceptUnclear,
    MissingSteps,
    MisreadPrompt,
    CalculationError,
    Custom,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MistakeStage {
    #[default]
    PendingRetry,
    Consolidating,
    Mastered,
    Archived,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamReviewCardDraft {
    pub draft_id: String,
    pub item_id: String,
    pub front: String,
    pub back: String,
    #[serde(default)]
    pub selected: bool,
    #[serde(default)]
    pub linked_card_id: Option<String>,
    #[serde(default)]
    pub similar_card_ids: Vec<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct ExamReviewDraft {
    pub selected_mistake_item_ids: Vec<String>,
    pub mistake_reasons: BTreeMap<String, MistakeReason>,
    pub mistake_custom_reasons: BTreeMap<String, String>,
    pub card_drafts: Vec<ExamReviewCardDraft>,
    pub create_correction_document: bool,
    pub correction_title: String,
    pub correction_notes: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamReviewPatch {
    #[serde(default)]
    pub grades: Vec<ExamGrade>,
    #[serde(default)]
    pub review_draft: Option<ExamReviewDraft>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExamReviewView {
    pub attempt: ExamAttempt,
    pub paper: ExamPaper,
    pub answers: Vec<ExamAnswer>,
    pub grades: Vec<ExamGrade>,
    pub score_summary: ExamScoreSummary,
    pub review_draft: ExamReviewDraft,
    #[serde(default)]
    pub receipt: Option<ExamReceipt>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamCommitRequest {
    pub attempt_id: String,
    pub expected_revision: u64,
    pub destination_page_id: String,
    #[serde(default)]
    pub selected_mistake_item_ids: Vec<String>,
    #[serde(default)]
    pub selected_card_draft_ids: Vec<String>,
    #[serde(default)]
    pub create_correction_document: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamReceipt {
    pub attempt_id: String,
    pub commit_hash: String,
    pub destination_page_id: String,
    pub record_id: String,
    #[serde(default)]
    pub task_instance_id: Option<String>,
    #[serde(default)]
    pub mistake_ids: Vec<String>,
    #[serde(default)]
    pub card_ids: Vec<String>,
    #[serde(default)]
    pub correction_doc_id: Option<String>,
    pub committed_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamCommitResult {
    pub receipt: ExamReceipt,
    pub score_summary: ExamScoreSummary,
    #[serde(default)]
    pub index_refresh_pending: bool,
    #[serde(default)]
    pub index_refresh_error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamRecord {
    pub record_id: String,
    pub attempt_id: String,
    pub paper_id: String,
    pub paper_version: u64,
    pub paper_title: String,
    pub destination_page_id: String,
    pub mode: ExamMode,
    #[serde(default)]
    pub goal_ids: Vec<String>,
    #[serde(default)]
    pub task_instance_id: Option<String>,
    pub assisted: bool,
    pub elapsed_ms: u64,
    pub score_summary: ExamScoreSummary,
    pub items: Vec<ExamItem>,
    pub keys: Vec<ExamKey>,
    pub evidences: Vec<ExamEvidence>,
    pub answers: Vec<ExamAnswer>,
    pub grades: Vec<ExamGrade>,
    pub committed_at_utc: i64,
    #[serde(default)]
    pub updated_at_utc: i64,
    #[serde(default)]
    pub deleted: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MistakeEventKind {
    Recorded,
    RetryPassed,
    RetryPartial,
    RetryFailed,
    Deferred,
    Archived,
    Restarted,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MistakeEvent {
    pub event_id: String,
    /// Deterministic ID derived from `origin_attempt_id + item_id`.
    pub mistake_id: String,
    pub page_id: String,
    pub origin_attempt_id: String,
    pub item_id: String,
    #[serde(default)]
    pub retry_attempt_id: Option<String>,
    #[serde(default)]
    pub parent_item_id: Option<String>,
    pub kind: MistakeEventKind,
    #[serde(default)]
    pub reason: MistakeReason,
    #[serde(default)]
    pub custom_reason: Option<String>,
    #[serde(default)]
    pub assisted: bool,
    pub local_date: String,
    #[serde(default)]
    pub next_retry_date: Option<String>,
    #[serde(default)]
    pub awarded_points_milli: u32,
    #[serde(default)]
    pub max_points_milli: u32,
    #[serde(default)]
    pub linked_card_id: Option<String>,
    #[serde(default)]
    pub goal_ids: Vec<String>,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default)]
    pub material_ids: Vec<String>,
    #[serde(default)]
    pub prompt_preview: String,
    pub at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MistakeSummary {
    pub mistake_id: String,
    pub page_id: String,
    pub origin_attempt_id: String,
    pub item_id: String,
    #[serde(default)]
    pub parent_item_id: Option<String>,
    pub prompt_preview: String,
    pub stage: MistakeStage,
    pub reason: MistakeReason,
    #[serde(default)]
    pub custom_reason: Option<String>,
    pub consecutive_independent_passes: u32,
    #[serde(default)]
    pub last_pass_local_date: Option<String>,
    #[serde(default)]
    pub next_retry_date: Option<String>,
    pub repeat_error_count: u32,
    pub last_attempt_utc: i64,
    #[serde(default)]
    pub linked_card_id: Option<String>,
    #[serde(default)]
    pub goal_ids: Vec<String>,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default)]
    pub material_ids: Vec<String>,
    #[serde(default)]
    pub is_private: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct MistakeFilter {
    pub goal_id: Option<String>,
    pub material_id: Option<String>,
    pub reason: Option<MistakeReason>,
    pub stage: Option<MistakeStage>,
    pub due_on_or_before_date: Option<String>,
    pub include_private: bool,
    pub limit: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MistakeActionRequest {
    pub event_id: String,
    pub mistake_id: String,
    pub page_id: String,
    pub kind: MistakeEventKind,
    pub local_date: String,
    #[serde(default)]
    pub next_retry_date: Option<String>,
    #[serde(default)]
    pub reason: Option<MistakeReason>,
    #[serde(default)]
    pub custom_reason: Option<String>,
    #[serde(default)]
    pub linked_card_id: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum ExamAiAction {
    GenerateItems,
    EvaluateAnswers,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiSelection {
    #[serde(default)]
    pub provider_id: Option<String>,
    #[serde(default)]
    pub attempt_id: Option<String>,
    #[serde(default)]
    pub paper_id: Option<String>,
    #[serde(default)]
    pub item_ids: Vec<String>,
    #[serde(default)]
    pub evidence_ids: Vec<String>,
    #[serde(default)]
    pub target_item_count: Option<u32>,
    #[serde(default)]
    pub requested_types: Vec<ExamItemType>,
    #[serde(default)]
    pub output_language: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiPreview {
    pub preview_token: String,
    pub action: ExamAiAction,
    pub provider_id: String,
    pub provider_name: String,
    pub model_id: String,
    pub endpoint_url: String,
    pub item_ids: Vec<String>,
    pub evidence_count: u32,
    pub image_count: u32,
    pub text_chars: u32,
    pub effective_is_private: bool,
    pub expires_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiItemError {
    pub item_id: String,
    pub code: String,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiGenerateOutput {
    pub items: Vec<ExamItem>,
    pub keys: Vec<ExamKey>,
    #[serde(default)]
    pub item_errors: Vec<ExamAiItemError>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiGradeSuggestion {
    pub item_id: String,
    pub suggested_points_milli: u32,
    pub rubric_marks: Vec<ExamRubricMark>,
    pub reason: String,
    #[serde(default)]
    pub unreadable: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamAiEvaluateOutput {
    pub suggestions: Vec<ExamAiGradeSuggestion>,
    #[serde(default)]
    pub item_errors: Vec<ExamAiItemError>,
}

/// Deterministic mistake ID derived from origin attempt + item ID (Section 5.1).
pub fn deterministic_mistake_id(origin_attempt_id: &str, item_id: &str) -> String {
    let raw = format!("mistake:{origin_attempt_id}:{item_id}");
    format!("mst_{}", &sha256_hex(raw.as_bytes())[..20])
}

/// Normalizes a question prompt stem for duplicate detection (Section 4.1).
pub fn normalize_exam_stem(prompt: &str) -> String {
    prompt
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
        .to_lowercase()
}

/// Validates an ExamItem + ExamKey pair strictly (unique option IDs, valid keys,
/// rubric point sum, evidence membership, text bounds, untrusted link sanitization).
pub fn validate_exam_item_and_key(
    item: &mut ExamItem,
    key: &mut ExamKey,
    allowed_evidence_ids: &BTreeSet<String>,
) -> SaltResult<()> {
    validate_study_id(&item.item_id)?;
    if key.item_id != item.item_id {
        return Err(SaltError::InvalidStudyDraft(
            "ExamKey item_id does not match ExamItem item_id".into(),
        ));
    }
    item.prompt = item.prompt.trim().to_string();
    sanitize_material_links(&mut item.prompt);
    key.explanation = key.explanation.trim().to_string();
    sanitize_material_links(&mut key.explanation);
    if item.prompt.is_empty() || item.prompt.chars().count() > 4_000 {
        return Err(SaltError::InvalidStudyDraft(
            "Exam item prompt must be 1..=4000 characters".into(),
        ));
    }
    if item.max_points_milli == 0 || item.max_points_milli > 1_000_000 {
        return Err(SaltError::InvalidStudyDraft(
            "Exam item max_points_milli must be in 1..=1_000_000".into(),
        ));
    }
    if !allowed_evidence_ids.is_empty() {
        if item.evidence_ids.is_empty() {
            return Err(SaltError::InvalidStudyDraft(
                "Exam item must reference at least one verified evidence_id".into(),
            ));
        }
        for ev_id in &item.evidence_ids {
            if !allowed_evidence_ids.contains(ev_id) {
                return Err(SaltError::InvalidStudyDraft(format!(
                    "Forged or unknown evidence_id '{ev_id}'"
                )));
            }
        }
    }
    let mut opt_ids = BTreeSet::new();
    for opt in &mut item.options {
        opt.text = opt.text.trim().to_string();
        sanitize_material_links(&mut opt.text);
        if opt.id.trim().is_empty() || opt.text.is_empty() || !opt_ids.insert(opt.id.clone()) {
            return Err(SaltError::InvalidStudyDraft(
                "Exam option IDs must be non-empty and unique with non-empty text".into(),
            ));
        }
    }
    match item.item_type {
        ExamItemType::SingleChoice => {
            if item.options.len() < 2 {
                return Err(SaltError::InvalidStudyDraft(
                    "SingleChoice requires at least 2 options".into(),
                ));
            }
            if key.correct_option_ids.len() != 1
                || !opt_ids.contains(&key.correct_option_ids[0])
            {
                return Err(SaltError::InvalidStudyDraft(
                    "SingleChoice must have exactly 1 valid correct option ID".into(),
                ));
            }
        }
        ExamItemType::MultipleChoice => {
            if item.options.len() < 2 {
                return Err(SaltError::InvalidStudyDraft(
                    "MultipleChoice requires at least 2 options".into(),
                ));
            }
            let uniq: BTreeSet<&String> = key.correct_option_ids.iter().collect();
            if uniq.is_empty()
                || uniq.len() != key.correct_option_ids.len()
                || !uniq.iter().all(|id| opt_ids.contains(*id))
            {
                return Err(SaltError::InvalidStudyDraft(
                    "MultipleChoice correct_option_ids must be non-empty, unique, and valid".into(),
                ));
            }
        }
        ExamItemType::FillBlank => {
            if key.accepted_answers.is_empty()
                || key.accepted_answers.iter().any(|a| a.trim().is_empty())
            {
                return Err(SaltError::InvalidStudyDraft(
                    "FillBlank requires at least one non-empty accepted answer".into(),
                ));
            }
        }
        ExamItemType::ShortAnswer | ExamItemType::Comprehensive => {
            if !key.rubric.is_empty() {
                let mut rp_ids = BTreeSet::new();
                let mut sum: u64 = 0;
                for rp in &mut key.rubric {
                    rp.description = rp.description.trim().to_string();
                    sanitize_material_links(&mut rp.description);
                    if rp.point_id.trim().is_empty()
                        || rp.description.is_empty()
                        || !rp_ids.insert(rp.point_id.clone())
                    {
                        return Err(SaltError::InvalidStudyDraft(
                            "Rubric point IDs must be unique and non-empty".into(),
                        ));
                    }
                    sum = sum.saturating_add(rp.max_points_milli as u64);
                }
                if sum != item.max_points_milli as u64 {
                    return Err(SaltError::InvalidStudyDraft(format!(
                        "Rubric sum ({sum}) does not equal item max_points_milli ({})",
                        item.max_points_milli
                    )));
                }
            }
        }
    }
    Ok(())
}

fn normalize_fill_blank(raw: &str, cfg: &ExamFillBlankConfig) -> String {
    let mut s = raw.replace("\r\n", "\n").trim().to_string();
    if cfg.ignore_whitespace {
        s = s.split_whitespace().collect::<Vec<_>>().join(" ");
    }
    if !cfg.case_sensitive {
        s = s.to_lowercase();
    }
    s
}

/// Automatically grades objective items according to Section 4.4 rules.
/// Returns `ExamGrade` with `awarded_points_milli: None` when manual review is required.
pub fn grade_objective_item(item: &ExamItem, key: &ExamKey, answer: Option<&ExamAnswer>) -> ExamGrade {
    match item.item_type {
        ExamItemType::SingleChoice => {
            let selected = answer.map(|a| a.selected_ids.as_slice()).unwrap_or(&[]);
            let pts = if selected.len() == 1
                && key.correct_option_ids.len() == 1
                && selected[0] == key.correct_option_ids[0]
            {
                item.max_points_milli
            } else {
                0
            };
            ExamGrade {
                item_id: item.item_id.clone(),
                auto_points_milli: Some(pts),
                awarded_points_milli: Some(pts),
                rubric_marks: Vec::new(),
                grader: ExamGraderKind::AutoObjective,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: if pts == item.max_points_milli {
                    "Matched correct option".into()
                } else if selected.is_empty() {
                    "Unanswered".into()
                } else {
                    "Selected option did not match key".into()
                },
                ai_suggested_points_milli: None,
                ai_reason: None,
            }
        }
        ExamItemType::MultipleChoice => {
            let selected_set: BTreeSet<&str> = answer
                .map(|a| a.selected_ids.iter().map(String::as_str).collect())
                .unwrap_or_default();
            let key_set: BTreeSet<&str> = key
                .correct_option_ids
                .iter()
                .map(String::as_str)
                .collect();
            let pts = if !key_set.is_empty() && selected_set == key_set {
                item.max_points_milli
            } else {
                0
            };
            ExamGrade {
                item_id: item.item_id.clone(),
                auto_points_milli: Some(pts),
                awarded_points_milli: Some(pts),
                rubric_marks: Vec::new(),
                grader: ExamGraderKind::AutoObjective,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: if pts == item.max_points_milli {
                    "Exact option set match".into()
                } else if selected_set.is_empty() {
                    "Unanswered".into()
                } else {
                    "Option set mismatch".into()
                },
                ai_suggested_points_milli: None,
                ai_reason: None,
            }
        }
        ExamItemType::FillBlank => {
            let cfg = item.fill_blank_config.clone().unwrap_or(ExamFillBlankConfig {
                case_sensitive: false,
                ignore_whitespace: true,
                numeric_tolerance_milli: None,
                unit_aliases: Vec::new(),
            });
            let text = answer.map(|a| a.text.as_str()).unwrap_or("").trim();
            if text.is_empty() && answer.is_none_or(|a| a.ink_ids.is_empty()) {
                return ExamGrade {
                    item_id: item.item_id.clone(),
                    auto_points_milli: Some(0),
                    awarded_points_milli: Some(0),
                    rubric_marks: Vec::new(),
                    grader: ExamGraderKind::AutoObjective,
                    accepted: true,
                    voided: false,
                    void_reason: None,
                    reason: "Blank answer".into(),
                    ai_suggested_points_milli: None,
                    ai_reason: None,
                };
            }
            let norm_ans = normalize_fill_blank(text, &cfg);
            let exact = key
                .accepted_answers
                .iter()
                .any(|acc| normalize_fill_blank(acc, &cfg) == norm_ans);
            let numeric_match = !exact
                && cfg.numeric_tolerance_milli.is_some_and(|tol_milli| {
                    let tol = tol_milli as f64 / 1000.0;
                    norm_ans.parse::<f64>().ok().is_some_and(|ans_val| {
                        key.accepted_answers.iter().any(|acc| {
                            normalize_fill_blank(acc, &cfg)
                                .parse::<f64>()
                                .ok()
                                .is_some_and(|k_val| (ans_val - k_val).abs() <= tol)
                        })
                    })
                });
            if exact || numeric_match {
                ExamGrade {
                    item_id: item.item_id.clone(),
                    auto_points_milli: Some(item.max_points_milli),
                    awarded_points_milli: Some(item.max_points_milli),
                    rubric_marks: Vec::new(),
                    grader: ExamGraderKind::AutoObjective,
                    accepted: true,
                    voided: false,
                    void_reason: None,
                    reason: "Matched accepted answer".into(),
                    ai_suggested_points_milli: None,
                    ai_reason: None,
                }
            } else {
                // Section 4.4: uncertain non-empty fill-blank goes to manual review rather than auto-zero!
                ExamGrade {
                    item_id: item.item_id.clone(),
                    auto_points_milli: None,
                    awarded_points_milli: None,
                    rubric_marks: Vec::new(),
                    grader: ExamGraderKind::SelfEval,
                    accepted: false,
                    voided: false,
                    void_reason: None,
                    reason: "Needs manual review to check equivalent phrasing".into(),
                    ai_suggested_points_milli: None,
                    ai_reason: None,
                }
            }
        }
        ExamItemType::ShortAnswer | ExamItemType::Comprehensive => ExamGrade {
            item_id: item.item_id.clone(),
            auto_points_milli: None,
            awarded_points_milli: None,
            rubric_marks: key
                .rubric
                .iter()
                .map(|r| ExamRubricMark {
                    point_id: r.point_id.clone(),
                    status: RubricMarkStatus::Missing,
                    awarded_points_milli: 0,
                    evidence_ids: Vec::new(),
                    note: String::new(),
                })
                .collect(),
            grader: ExamGraderKind::SelfEval,
            accepted: false,
            voided: false,
            void_reason: None,
            reason: "Awaiting rubric review".into(),
            ai_suggested_points_milli: None,
            ai_reason: None,
        },
    }
}

/// Computes integer-scaled score summary obeying Section 4.4:
/// - Voided items are excluded from denominator.
/// - Pending items are counted separately; percentage is only emitted when all valid items are confirmed and valid > 0.
pub fn compute_exam_score_summary(items: &[ExamItem], grades: &[ExamGrade]) -> SaltResult<ExamScoreSummary> {
    let grade_by_id: BTreeMap<&str, &ExamGrade> = grades
        .iter()
        .map(|g| (g.item_id.as_str(), g))
        .collect();
    let mut confirmed_points_milli: u32 = 0;
    let mut pending_points_milli: u32 = 0;
    let mut effective_max_points_milli: u32 = 0;
    let mut voided_item_count: u32 = 0;
    let mut pending_item_count: u32 = 0;
    let mut valid_item_count: u32 = 0;

    for item in items {
        let grade = grade_by_id.get(item.item_id.as_str()).copied();
        if grade.is_some_and(|g| g.voided) {
            voided_item_count += 1;
            continue;
        }
        valid_item_count += 1;
        effective_max_points_milli = effective_max_points_milli.saturating_add(item.max_points_milli);

        if let Some(g) = grade {
            // Validate rubric marks uniqueness & bounds
            if !g.rubric_marks.is_empty() {
                let mut seen = BTreeSet::new();
                for rm in &g.rubric_marks {
                    if !seen.insert(rm.point_id.as_str()) {
                        return Err(SaltError::InvalidInput(format!(
                            "Duplicate rubric point '{}' in grade for {}",
                            rm.point_id, item.item_id
                        )));
                    }
                }
            }
            if g.accepted {
                if let Some(awarded) = g.awarded_points_milli {
                    if awarded > item.max_points_milli {
                        return Err(SaltError::InvalidInput(format!(
                            "Awarded points ({awarded}) exceed max_points_milli ({}) for {}",
                            item.max_points_milli, item.item_id
                        )));
                    }
                    confirmed_points_milli = confirmed_points_milli.saturating_add(awarded);
                    continue;
                }
            }
        }
        pending_item_count += 1;
        pending_points_milli = pending_points_milli.saturating_add(item.max_points_milli);
    }

    let percentage_x100 = if valid_item_count > 0 && pending_item_count == 0 && effective_max_points_milli > 0 {
        let pct = ((confirmed_points_milli as u64) * 10_000 + (effective_max_points_milli as u64) / 2)
            / (effective_max_points_milli as u64);
        Some(pct as u32)
    } else {
        None
    };

    Ok(ExamScoreSummary {
        confirmed_points_milli,
        pending_points_milli,
        effective_max_points_milli,
        voided_item_count,
        pending_item_count,
        valid_item_count,
        percentage_x100,
    })
}

pub fn compute_exam_commit_hash(
    attempt_id: &str,
    paper_id: &str,
    paper_version: u64,
    destination_page_id: &str,
    grades: &[ExamGrade],
    request: &ExamCommitRequest,
    review_draft: &ExamReviewDraft,
) -> SaltResult<String> {
    let mut sorted_grades = grades.to_vec();
    sorted_grades.sort_by(|a, b| a.item_id.cmp(&b.item_id));
    let mut selected_mistakes = request.selected_mistake_item_ids.clone();
    selected_mistakes.sort();
    selected_mistakes.dedup();
    let mut selected_cards = request.selected_card_draft_ids.clone();
    selected_cards.sort();
    selected_cards.dedup();
    let bytes = serde_json::to_vec(&(
        attempt_id,
        paper_id,
        paper_version,
        destination_page_id,
        sorted_grades,
        selected_mistakes,
        selected_cards,
        request.create_correction_document,
        review_draft,
    ))
    .map_err(|e| SaltError::InvalidInput(e.to_string()))?;
    Ok(sha256_hex(&bytes))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Section 4.4 acceptance fixture:
    /// 5 items x 20 pts: Q1=20, Q2=20, Q3=0 (confirmed fill-blank), Q4=12 (handwritten), Q5=voided.
    /// Result: 52/80 = 65% (6500 x100).
    #[test]
    fn section_4_4_score_52_of_80_and_edge_cases() {
        let items: Vec<ExamItem> = (1..=5)
            .map(|i| ExamItem {
                item_id: format!("q{i}"),
                item_type: if i <= 2 {
                    ExamItemType::SingleChoice
                } else if i == 3 {
                    ExamItemType::FillBlank
                } else {
                    ExamItemType::ShortAnswer
                },
                prompt: format!("Question {i}"),
                options: Vec::new(),
                max_points_milli: 20_000,
                evidence_ids: vec!["ev1".into()],
                origin: None,
                fill_blank_config: None,
            })
            .collect();

        let grades = vec![
            ExamGrade {
                item_id: "q1".into(),
                auto_points_milli: Some(20_000),
                awarded_points_milli: Some(20_000),
                rubric_marks: vec![],
                grader: ExamGraderKind::AutoObjective,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: String::new(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            },
            ExamGrade {
                item_id: "q2".into(),
                auto_points_milli: Some(20_000),
                awarded_points_milli: Some(20_000),
                rubric_marks: vec![],
                grader: ExamGraderKind::AutoObjective,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: String::new(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            },
            ExamGrade {
                item_id: "q3".into(),
                auto_points_milli: None,
                awarded_points_milli: Some(0),
                rubric_marks: vec![],
                grader: ExamGraderKind::SelfEval,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: "Wrong term".into(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            },
            ExamGrade {
                item_id: "q4".into(),
                auto_points_milli: None,
                awarded_points_milli: Some(12_000),
                rubric_marks: vec![],
                grader: ExamGraderKind::SelfEval,
                accepted: true,
                voided: false,
                void_reason: None,
                reason: "Partial".into(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            },
            ExamGrade {
                item_id: "q5".into(),
                auto_points_milli: None,
                awarded_points_milli: None,
                rubric_marks: vec![],
                grader: ExamGraderKind::ManualAdjusted,
                accepted: true,
                voided: true,
                void_reason: Some("Ambiguous prompt".into()),
                reason: String::new(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            },
        ];

        let summary = compute_exam_score_summary(&items, &grades).unwrap();
        assert_eq!(summary.confirmed_points_milli, 52_000);
        assert_eq!(summary.effective_max_points_milli, 80_000);
        assert_eq!(summary.pending_points_milli, 0);
        assert_eq!(summary.voided_item_count, 1);
        assert_eq!(summary.valid_item_count, 4);
        assert_eq!(summary.percentage_x100, Some(6500));

        // All voided -> no valid score percentage
        let all_void: Vec<ExamGrade> = items
            .iter()
            .map(|it| ExamGrade {
                item_id: it.item_id.clone(),
                auto_points_milli: None,
                awarded_points_milli: None,
                rubric_marks: vec![],
                grader: ExamGraderKind::ManualAdjusted,
                accepted: true,
                voided: true,
                void_reason: Some("Void".into()),
                reason: String::new(),
                ai_suggested_points_milli: None,
                ai_reason: None,
            })
            .collect();
        let no_valid = compute_exam_score_summary(&items, &all_void).unwrap();
        assert_eq!(no_valid.valid_item_count, 0);
        assert_eq!(no_valid.percentage_x100, None);

        // Out-of-bounds score rejected
        let mut bad = grades.clone();
        bad[0].awarded_points_milli = Some(25_000);
        assert!(compute_exam_score_summary(&items, &bad).is_err());
    }
}
