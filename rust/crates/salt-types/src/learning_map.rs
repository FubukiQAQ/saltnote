use crate::{AnchorKind, NamedPageRange, PageRange, PdfAnnotationKind};
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum BacklinkObjectKind {
    Note,
    Flashcard,
    Annotation,
    InkPage,
    Recall,
    ExamItem,
    Mistake,
}

impl BacklinkObjectKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Note => "note",
            Self::Flashcard => "flashcard",
            Self::Annotation => "annotation",
            Self::InkPage => "ink_page",
            Self::Recall => "recall",
            Self::ExamItem => "exam_item",
            Self::Mistake => "mistake",
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BacklinkOccurrence {
    pub occurrence: u32,
    pub ref_id: Option<String>,
    pub page_index: Option<u32>,
    pub source_hash: Option<String>,
    pub char_offset: Option<u32>,
    pub anchor_kind: Option<AnchorKind>,
    pub snippet: Option<String>,
    pub is_stale: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialBacklinkItem {
    pub object_kind: BacklinkObjectKind,
    pub object_id: String,
    pub from_page_id: String,
    pub from_page_title: String,
    pub from_doc_id: Option<String>,
    pub title: String,
    pub summary: String,
    pub is_private_source: bool,
    pub has_stale_ref: bool,
    pub occurrence_count: u32,
    pub occurrences: Vec<BacklinkOccurrence>,
    pub updated_at_utc: i64,
    pub is_due: Option<bool>,
    pub is_leech: Option<bool>,
    pub annotation_kind: Option<PdfAnnotationKind>,
    pub stroke_count: Option<u32>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ListMaterialBacklinksRequest {
    pub material_id: String,
    pub source_hash: Option<String>,
    pub page_index: Option<u32>,
    pub ref_id: Option<String>,
    pub kind: Option<BacklinkObjectKind>,
    #[serde(default)]
    pub material_only: bool,
    #[serde(default)]
    pub include_private: bool,
    pub cursor: Option<String>,
    pub limit: Option<u32>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct ListMaterialBacklinksResult {
    pub items: Vec<MaterialBacklinkItem>,
    pub next_cursor: Option<String>,
    pub stale_count: u32,
    pub index_refresh_pending: bool,
}

// ============================================================================
// Salt Atlas Learning Map & Scoped Review (v0.8-beta Section 6)
// ============================================================================

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AtlasStatus {
    Incomplete,
    Unassessed,
    FocusReview,
    DueReview,
    RecentlyStable,
    Learning,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AtlasReasonCode {
    PendingSync,
    IndexRefreshPending,
    StateRefreshNeeded,
    NoReviewsYet,
    HasUnpracticedCards,
    HasLeechCard,
    LowRetrievability,
    HasDueCards,
    HighRetrievability,
    InProgress,
    HasAnnotationsOnly,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AtlasPageSummary {
    pub page_index: u32,
    pub status: AtlasStatus,
    pub reasons: Vec<AtlasReasonCode>,
    pub linked_card_count: u32,
    pub assessed_card_count: u32,
    pub unpracticed_card_count: u32,
    pub due_card_count: u32,
    pub leech_card_count: u32,
    pub estimated_retrievability: Option<f32>,
    pub retrievability_sample_count: u32,
    pub min_retrievability: Option<f32>,
    pub risk_card_ids: Vec<String>,
    pub annotation_count: u32,
    pub ink_stroke_count: u32,
    pub recall_count: u32,
    pub last_recall_utc: Option<i64>,
    pub last_recall_assisted: Option<bool>,
    #[serde(default)]
    pub adopted_missing_count: u32,
    #[serde(default)]
    pub recall_created_card_count: u32,
    #[serde(default)]
    pub exam_count: u32,
    #[serde(default)]
    pub open_mistake_count: u32,
    pub state_refresh_needed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AtlasAggregateMetrics {
    pub status: AtlasStatus,
    pub reasons: Vec<AtlasReasonCode>,
    pub total_pages: Option<u32>,
    pub linked_page_count: u32,
    pub assessed_page_count: u32,
    pub distinct_card_count: u32,
    pub assessed_card_count: u32,
    pub unpracticed_card_count: u32,
    pub due_card_count: u32,
    pub leech_card_count: u32,
    pub estimated_retrievability: Option<f32>,
    pub retrievability_sample_count: u32,
    pub min_retrievability: Option<f32>,
    pub risk_card_ids: Vec<String>,
    pub annotation_page_count: u32,
    pub recall_count: u32,
    pub last_recall_utc: Option<i64>,
    pub last_recall_assisted: Option<bool>,
    #[serde(default)]
    pub adopted_missing_count: u32,
    #[serde(default)]
    pub recall_created_card_count: u32,
    #[serde(default)]
    pub exam_count: u32,
    #[serde(default)]
    pub open_mistake_count: u32,
    pub state_refresh_needed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AtlasRangeSummary {
    pub name: String,
    pub ranges: Vec<PageRange>,
    pub metrics: AtlasAggregateMetrics,
}

#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialAtlasRequest {
    pub material_id: String,
    pub source_hash: String,
    pub total_pages: Option<u32>,
    #[serde(default)]
    pub ranges: Vec<PageRange>,
    #[serde(default)]
    pub named_ranges: Vec<NamedPageRange>,
    pub as_of_utc_ms: Option<i64>,
    #[serde(default)]
    pub include_private: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MaterialAtlasSummary {
    pub material_id: String,
    pub source_hash: String,
    pub as_of_utc_ms: i64,
    pub whole: AtlasAggregateMetrics,
    pub selected_scope: Option<AtlasAggregateMetrics>,
    pub named_ranges: Vec<AtlasRangeSummary>,
    pub pages: Vec<AtlasPageSummary>,
    pub priority_pages: Vec<u32>,
    pub index_refresh_pending: bool,
    pub pending_sync: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AtlasPageCardItem {
    pub card_id: String,
    pub page_id: String,
    pub front: String,
    pub is_due: bool,
    pub is_leech: bool,
    pub is_unpracticed: bool,
    pub retrievability: Option<f32>,
    pub due_at_utc: i64,
    pub reps: u32,
    pub lapses: u32,
    pub state: u8,
    pub ref_ids: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct AtlasPageDetail {
    pub summary: AtlasPageSummary,
    pub cards: Vec<AtlasPageCardItem>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum ReviewScope {
    Normal,
    Page {
        page_id: String,
    },
    Tag {
        tag: String,
    },
    Material {
        material_id: String,
        source_hash: String,
        #[serde(default)]
        page_ranges: Vec<PageRange>,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialReviewSessionRequest {
    pub material_id: String,
    pub source_hash: String,
    #[serde(default)]
    pub page_ranges: Vec<PageRange>,
    #[serde(default)]
    pub budget_seconds: u32,
    #[serde(default = "default_energy_level")]
    pub energy_level: u8,
    #[serde(default = "default_rescue_mode")]
    pub rescue_mode: bool,
    pub as_of_utc_ms: Option<i64>,
}

fn default_energy_level() -> u8 {
    2
}

fn default_rescue_mode() -> bool {
    true
}
