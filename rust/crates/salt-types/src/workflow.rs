use crate::{MaterialItemView, SaltError, SaltResult};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashSet};
use serde_json::{json, Value};
use std::fmt;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PdfErrorCode {
    NoTextLayer,
    PartialExtraction,
    Encrypted,
    Corrupted,
    BudgetExceeded,
    FileMissing,
    SourceVersionChanged,
    SessionInvalid,
    VisionUnsupported,
    InputLimitExceeded,
    PermissionDenied,
    PageCountMismatch,
    VaultAssetPending,
}

impl PdfErrorCode {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::NoTextLayer => "no_text_layer",
            Self::PartialExtraction => "partial_extraction",
            Self::Encrypted => "encrypted",
            Self::Corrupted => "corrupted",
            Self::BudgetExceeded => "budget_exceeded",
            Self::FileMissing => "file_missing",
            Self::SourceVersionChanged => "source_version_changed",
            Self::SessionInvalid => "session_invalid",
            Self::VisionUnsupported => "vision_unsupported",
            Self::InputLimitExceeded => "input_limit_exceeded",
            Self::PermissionDenied => "permission_denied",
            Self::PageCountMismatch => "page_count_mismatch",
            Self::VaultAssetPending => "vault_asset_pending",
        }
    }

    pub fn error(self, message: impl Into<String>) -> SaltError {
        SaltError::PdfExtraction {
            code: self,
            message: message.into(),
        }
    }
}

impl fmt::Display for PdfErrorCode {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(self.as_str())
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PdfParagraph {
    pub paragraph_id: String,
    pub text: String,
    /// Unicode scalar offsets in the page text, with two newlines between paragraphs.
    pub char_start: u32,
    pub char_end: u32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PdfPageStatus {
    Available,
    NoTextLayer,
    DecodeFailed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PdfPageText {
    pub page_index: u32,
    pub status: PdfPageStatus,
    pub paragraphs: Vec<PdfParagraph>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialSourceRef {
    pub ref_id: String,
    pub material_id: String,
    pub page_id: String,
    pub source_hash: String,
    pub page_index: u32,
    pub paragraph_id: String,
    pub excerpt: String,
    pub created_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WorkflowCommitReceipt {
    pub run_id: String,
    pub page_id: String,
    pub material_id: String,
    pub doc_id: Option<String>,
    pub card_ids: Vec<String>,
    pub source_ref_ids: Vec<String>,
    pub committed_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct CardMaterialSourceSummary {
    pub material_id: String,
    pub ref_id: String,
    pub page_index: u32,
    pub paragraph_id: String,
    pub excerpt: String,
    #[serde(default)]
    pub source_hash: String,
    #[serde(default)]
    pub owner_page_id: String,
    #[serde(default)]
    pub anchor_kind: Option<crate::AnchorKind>,
    #[serde(default)]
    pub material_title: Option<String>,
}

impl From<MaterialSourceRef> for CardMaterialSourceSummary {
    fn from(source: MaterialSourceRef) -> Self {
        Self {
            material_id: source.material_id,
            ref_id: source.ref_id,
            page_index: source.page_index,
            paragraph_id: source.paragraph_id,
            excerpt: source.excerpt,
            source_hash: source.source_hash,
            owner_page_id: source.page_id,
            anchor_kind: None,
            material_title: None,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MaterialSourceStatus {
    Ready,
    MissingFile,
    VersionChanged,
    VaultAssetPending,
    NotFound,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ResolvedMaterialSource {
    pub status: MaterialSourceStatus,
    pub source_ref: Option<MaterialSourceRef>,
    pub excerpt: Option<String>,
    pub page_index: Option<u32>,
    pub paragraph_id: Option<String>,
    pub material_view: Option<MaterialItemView>,
    pub file_path: Option<String>,
    pub snapshot_file_path: Option<String>,
    pub paragraphs: Vec<PdfParagraph>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub anchor_detail: Option<crate::MaterialAnchorDetail>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub anchor_fallback_reason: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub annotation_note: Option<String>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum StudyCardStyle {
    #[default]
    #[serde(alias = "question_answer")]
    Qa,
    Cloze,
    Concept,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct StudyDraftParams {
    pub output_language: String,
    pub card_style: StudyCardStyle,
    pub card_count: u32,
    pub include_notes: bool,
    pub include_cards: bool,
}

impl Default for StudyDraftParams {
    fn default() -> Self {
        Self {
            output_language: "follow_ui".into(),
            card_style: StudyCardStyle::Qa,
            card_count: 5,
            include_notes: true,
            include_cards: true,
        }
    }
}

impl StudyDraftParams {
    pub fn validate(&self) -> SaltResult<()> {
        if self.card_count > 30
            || (self.include_cards && self.card_count == 0)
            || (!self.include_cards && !self.include_notes)
            || self.output_language.trim().is_empty()
            || self.output_language.chars().count() > 80
            || self.output_language.chars().any(char::is_control)
        {
            return Err(SaltError::InvalidInput(
                "Choose at least one output, 1–30 cards when enabled, and a valid output language"
                    .into(),
            ));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StudyDraftBundle {
    pub note: Option<StudyDraftNote>,
    pub cards: Vec<StudyDraftCard>,
}

fn selected_by_default() -> bool {
    true
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StudyDraftNote {
    pub title: String,
    pub sections: Vec<StudyDraftSection>,
    #[serde(default = "selected_by_default")]
    pub selected: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StudyDraftSection {
    pub heading: String,
    pub body_markdown: String,
    pub source_paragraph_ids: Vec<String>,
    #[serde(default = "selected_by_default")]
    pub selected: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StudyDraftCard {
    pub front: String,
    pub back: String,
    pub source_paragraph_ids: Vec<String>,
    #[serde(default = "selected_by_default")]
    pub selected: bool,
}

impl StudyDraftBundle {
    pub fn validate(&self, params: &StudyDraftParams, pages: &[PdfPageText]) -> SaltResult<()> {
        if self.note.is_some() != params.include_notes
            || self.cards.len()
                != if params.include_cards {
                    params.card_count as usize
                } else {
                    0
                }
        {
            return Err(SaltError::InvalidStudyDraft(
                "The response does not contain the requested note and card count".into(),
            ));
        }
        let known: HashSet<&str> = pages
            .iter()
            .flat_map(|page| &page.paragraphs)
            .map(|paragraph| paragraph.paragraph_id.as_str())
            .collect();
        let validate_sources = |ids: &[String]| {
            if ids.is_empty() || ids.len() > 30 {
                return Err(SaltError::InvalidStudyDraft(
                    "Each section or card must cite 1–30 source paragraphs".into(),
                ));
            }
            let mut seen = HashSet::new();
            for id in ids {
                if !known.contains(id.as_str()) {
                    return Err(SaltError::InvalidStudyDraft(
                        "A citation references a paragraph outside the selected PDF pages".into(),
                    ));
                }
                if !seen.insert(id) {
                    return Err(SaltError::InvalidStudyDraft(
                        "Duplicate source citation".into(),
                    ));
                }
            }
            Ok(())
        };

        if let Some(note) = &self.note {
            validate_text(&note.title, "Note title", 160, true)?;
            if note.sections.is_empty() || note.sections.len() > 40 {
                return Err(SaltError::InvalidStudyDraft(
                    "A note must contain 1–40 sections".into(),
                ));
            }
            for section in &note.sections {
                validate_text(&section.heading, "Section heading", 160, true)?;
                validate_text(&section.body_markdown, "Section body", 12_000, false)?;
                validate_sources(&section.source_paragraph_ids)?;
            }
        }
        for card in &self.cards {
            validate_text(&card.front, "Card front", 2_000, false)?;
            validate_text(&card.back, "Card back", 4_000, false)?;
            validate_sources(&card.source_paragraph_ids)?;
        }
        Ok(())
    }

    pub fn sanitize_material_links(&mut self) {
        if let Some(note) = &mut self.note {
            sanitize_material_links(&mut note.title);
            for section in &mut note.sections {
                sanitize_material_links(&mut section.heading);
                sanitize_material_links(&mut section.body_markdown);
            }
        }
        for card in &mut self.cards {
            sanitize_material_links(&mut card.front);
            sanitize_material_links(&mut card.back);
        }
    }
}

pub fn validate_text(value: &str, field: &str, max: usize, single_line: bool) -> SaltResult<()> {
    if value.trim().is_empty()
        || value.chars().count() > max
        || value
            .chars()
            .any(|c| c.is_control() && (single_line || !matches!(c, '\n' | '\r' | '\t')))
    {
        return Err(SaltError::InvalidStudyDraft(format!(
            "{field} must contain 1–{max} valid characters"
        )));
    }
    Ok(())
}

/// Remove Markdown links targeting the material scheme, and neutralize bare or raw HTML URLs.
pub fn sanitize_material_links(text: &mut String) {
    use pulldown_cmark::{Event, Parser, Tag};
    let visible_text = |markdown: &str| {
        Parser::new(markdown)
            .filter_map(|event| match event {
                Event::Text(label) | Event::Code(label) => Some(label.into_string()),
                _ => None,
            })
            .collect::<String>()
    };
    let mut edits = Vec::new();
    let mut end = 0;
    for (event, range) in Parser::new(text).into_offset_iter() {
        if range.is_empty() || range.start < end {
            continue;
        }
        let raw = &text[range.clone()];
        let replacement = match event {
            Event::Start(Tag::Link { dest_url, .. } | Tag::Image { dest_url, .. })
                if is_material_url(&dest_url) =>
            {
                visible_text(raw).replace(['[', ']', '<', '>'], "")
            }
            Event::Html(_) | Event::InlineHtml(_)
                if visible_text(&raw.replace(['<', '>'], " "))
                    .to_ascii_lowercase()
                    .contains("salt-material:") =>
            {
                raw.replace('<', "&lt;").replace('>', "&gt;")
            }
            _ => continue,
        };
        end = range.end;
        edits.push((range, replacement));
    }
    for (range, replacement) in edits.into_iter().rev() {
        text.replace_range(range, &replacement);
    }
    // Also catch raw HTML, bare URLs and any schemes exposed by Markdown unescaping.
    let lower = text.to_ascii_lowercase();
    for (start, _) in lower.rmatch_indices("salt-material") {
        let end = start + "salt-material".len();
        if lower[end..].starts_with([':', '&', '\\', '%']) {
            text.replace_range(start..end, "salt material");
        }
    }
}

fn is_material_url(destination: &str) -> bool {
    destination
        .trim_start()
        .get(.."salt-material:".len())
        .is_some_and(|prefix| prefix.eq_ignore_ascii_case("salt-material:"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn strips_material_links_without_affecting_normal_markdown() {
        let mut body = concat!(
            "[fake](salt-material://material?ref=forged) ",
            "[encoded](salt-material&#58;//material) ",
            "[ordinary](https://example.org) ",
            "<salt-material://another> ",
            "<a href='&#115;alt-material&#58;//html'>raw</a> ",
            "Salt-Material://bare"
        )
        .to_owned();
        sanitize_material_links(&mut body);
        assert!(body.contains("fake encoded [ordinary](https://example.org)"));
        assert!(body.contains("&lt;a href="));
        assert!(!body.to_ascii_lowercase().contains("salt-material://"));
        let once = body.clone();
        sanitize_material_links(&mut body);
        assert_eq!(body, once);
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowDefinition {
    pub schema_version: u32,
    pub template_id: String,
    pub name: String,
    pub description: String,
    pub revision: u32,
    pub is_builtin: bool,
    pub nodes: Vec<WorkflowNode>,
    pub edges: Vec<WorkflowEdge>,
    #[serde(default)]
    pub layout: Option<WorkflowEditorLayout>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowEditorLayout {
    #[serde(default)]
    pub nodes: BTreeMap<String, WorkflowNodeLayout>,
    #[serde(default = "default_zoom")]
    pub zoom: f64,
}

fn default_zoom() -> f64 {
    1.0
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowNodeLayout {
    pub x: f64,
    pub y: f64,
    #[serde(default)]
    pub collapsed: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct WorkflowNode {
    pub node_id: String,
    pub node_type: String,
    pub node_version: u32,
    #[serde(default = "empty_params")]
    pub params: Value,
}

fn empty_params() -> Value {
    json!({})
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WorkflowEdge {
    pub from_node_id: String,
    pub from_port: String,
    pub to_node_id: String,
    pub to_port: String,
}

impl WorkflowDefinition {
    #[doc(hidden)]
    pub fn node(&self, node_type: &str) -> &WorkflowNode {
        self.nodes
            .iter()
            .find(|node| node.node_type == node_type)
            .expect("validated workflow has each required node")
    }
}


#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default, deny_unknown_fields)]
pub struct ExtractionBudget {
    pub max_pages: usize,
    pub max_decompressed_bytes: usize,
    pub max_text_bytes: usize,
}

impl Default for ExtractionBudget {
    fn default() -> Self {
        Self {
            max_pages: 60,
            max_decompressed_bytes: 24 * 1024 * 1024,
            max_text_bytes: 2 * 1024 * 1024,
        }
    }
}

impl ExtractionBudget {
    pub fn validate(self) -> SaltResult<()> {
        let default = Self::default();
        if !(1..=default.max_pages).contains(&self.max_pages)
            || !(1..=default.max_decompressed_bytes).contains(&self.max_decompressed_bytes)
            || !(1..=default.max_text_bytes).contains(&self.max_text_bytes)
        {
            return Err(SaltError::InvalidInput(
                "PDF budgets must be positive and within the default safety limits".into(),
            ));
        }
        Ok(())
    }
}


#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum RunStatus {
    Extracting,
    AwaitingPartialConfirmation,
    Generating,
    ReadyForReview,
    Committing,
    Committed,
    Failed,
    Cancelled,
    Interrupted,
}

impl RunStatus {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Extracting => "extracting",
            Self::AwaitingPartialConfirmation => "awaiting_partial_confirmation",
            Self::Generating => "generating",
            Self::ReadyForReview => "ready_for_review",
            Self::Committing => "committing",
            Self::Committed => "committed",
            Self::Failed => "failed",
            Self::Cancelled => "cancelled",
            Self::Interrupted => "interrupted",
        }
    }
}


#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExtractionWarning {
    pub code: PdfErrorCode,
    pub failed_page_indices: Vec<u32>,
    pub available_page_indices: Vec<u32>,
}
