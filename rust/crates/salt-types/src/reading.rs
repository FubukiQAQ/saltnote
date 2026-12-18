use crate::{MaterialSourceStatus, PdfPageText, SaltError, SaltResult};
use pulldown_cmark::{CowStr, Event, LinkType, Parser, Tag, TagEnd};
use serde::{Deserialize, Serialize};
use std::fmt;

pub const PAGE_COORD_VERSION: u32 = 1;
pub const PAGE_LOGICAL_LONG_EDGE: f32 = 1600.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub struct PageRange {
    pub start_page: u32,
    pub end_page: u32,
}

/// Validates inclusive physical page ranges. Adjacent ranges are kept separate.
pub fn normalize_page_ranges(
    ranges: &[PageRange],
    page_count: Option<u32>,
) -> SaltResult<Vec<PageRange>> {
    if ranges.iter().any(|range| {
        range.start_page > range.end_page || page_count.is_some_and(|count| range.end_page >= count)
    }) {
        return Err(SaltError::InvalidInput(
            "Invalid physical page range".into(),
        ));
    }

    let mut sorted = ranges.to_vec();
    sorted.sort_unstable_by_key(|range| (range.start_page, range.end_page));
    let mut normalized: Vec<PageRange> = Vec::new();
    for range in sorted {
        match normalized.last_mut() {
            Some(last) if range.start_page <= last.end_page => {
                last.end_page = last.end_page.max(range.end_page);
            }
            _ => normalized.push(range),
        }
    }
    Ok(normalized)
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum AnchorKind {
    Paragraph,
    Region,
    Page,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct NormalizedRect {
    pub x0: f32,
    pub y0: f32,
    pub x1: f32,
    pub y1: f32,
}

impl NormalizedRect {
    pub fn validate(self) -> SaltResult<()> {
        if !(0.0 <= self.x0
            && self.x0 < self.x1
            && self.x1 <= 1.0
            && 0.0 <= self.y0
            && self.y0 < self.y1
            && self.y1 <= 1.0)
        {
            return Err(SaltError::InvalidInput(
                "Invalid normalized page rectangle".into(),
            ));
        }
        Ok(())
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PageGeometry {
    pub coord_version: u32,
    /// Dimensions of the rotated visible page in points.
    pub width_pts: f32,
    pub height_pts: f32,
    pub rotation_deg: u16,
    /// Effective box in unrotated PDF user space, with Y increasing upward.
    pub crop_box: [f32; 4],
    pub logical_width: f32,
    pub logical_height: f32,
    pub aspect_ratio: f32,
}

impl PageGeometry {
    pub fn contains_logical(self, x: f32, y: f32) -> bool {
        (0.0..=self.logical_width).contains(&x) && (0.0..=self.logical_height).contains(&y)
    }

    pub fn validate(self) -> SaltResult<()> {
        if ![
            self.width_pts,
            self.height_pts,
            self.logical_width,
            self.logical_height,
            self.aspect_ratio,
        ]
        .into_iter()
        .all(|value| value.is_finite() && value > 0.0)
            || self.logical_width > PAGE_LOGICAL_LONG_EDGE
            || self.logical_height > PAGE_LOGICAL_LONG_EDGE
        {
            return Err(SaltError::InvalidInput(
                "Invalid PDF page dimensions".into(),
            ));
        }
        let horizontal = if matches!(self.rotation_deg, 90 | 270) {
            self.crop_box[3] - self.crop_box[1]
        } else {
            self.crop_box[2] - self.crop_box[0]
        };
        let expected = Self::from_pdf_box(
            self.crop_box,
            self.rotation_deg,
            self.width_pts / horizontal,
        )?;
        if !expected.is_compatible(self) {
            return Err(SaltError::InvalidInput("Invalid PDF page geometry".into()));
        }
        Ok(())
    }

    pub fn is_compatible(self, other: Self) -> bool {
        let near = |a: f32, b: f32| (a - b).abs() <= 0.001;
        self.coord_version == other.coord_version
            && self.rotation_deg == other.rotation_deg
            && near(self.width_pts, other.width_pts)
            && near(self.height_pts, other.height_pts)
            && near(self.logical_width, other.logical_width)
            && near(self.logical_height, other.logical_height)
            && near(self.aspect_ratio, other.aspect_ratio)
            && self
                .crop_box
                .into_iter()
                .zip(other.crop_box)
                .all(|(a, b)| near(a, b))
    }

    pub fn from_crop_box(crop_box: [f32; 4], rotation_deg: u16) -> SaltResult<Self> {
        Self::from_pdf_box(crop_box, rotation_deg, 1.0)
    }

    pub fn from_pdf_box(
        crop_box: [f32; 4],
        rotation_deg: u16,
        points_per_unit: f32,
    ) -> SaltResult<Self> {
        let [x0, y0, x1, y1] = crop_box;
        let width = (x1 - x0) * points_per_unit;
        let height = (y1 - y0) * points_per_unit;
        let invalid = || SaltError::InvalidInput("Invalid PDF page geometry".into());
        if !width.is_finite()
            || !height.is_finite()
            || width <= 0.0
            || height <= 0.0
            || !points_per_unit.is_finite()
            || points_per_unit <= 0.0
        {
            return Err(invalid());
        }
        let (width_pts, height_pts) = match rotation_deg {
            0 | 180 => (width, height),
            90 | 270 => (height, width),
            _ => return Err(invalid()),
        };
        let long_edge = width_pts.max(height_pts);
        let logical_width = width_pts / long_edge * PAGE_LOGICAL_LONG_EDGE;
        let logical_height = height_pts / long_edge * PAGE_LOGICAL_LONG_EDGE;
        let aspect_ratio = width_pts / height_pts;
        if logical_width <= 0.0 || logical_height <= 0.0 || !aspect_ratio.is_finite() {
            return Err(invalid());
        }
        Ok(Self {
            coord_version: PAGE_COORD_VERSION,
            width_pts,
            height_pts,
            rotation_deg,
            crop_box,
            logical_width,
            logical_height,
            aspect_ratio,
        })
    }
}

/// Maps a rotated, Y-down logical page to a viewport with one uniform scale.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct PageTransform {
    geometry: PageGeometry,
    origin: [f32; 2],
    scale: f32,
}

impl PageTransform {
    pub fn new(geometry: PageGeometry, origin: [f32; 2], scale: f32) -> SaltResult<Self> {
        if geometry.coord_version != PAGE_COORD_VERSION
            || !geometry.crop_box.into_iter().all(f32::is_finite)
            || geometry.crop_box[0] >= geometry.crop_box[2]
            || geometry.crop_box[1] >= geometry.crop_box[3]
            || !matches!(geometry.rotation_deg, 0 | 90 | 180 | 270)
            || ![geometry.logical_width, geometry.logical_height, scale]
                .into_iter()
                .all(|value| value.is_finite() && value > 0.0)
            || !origin.into_iter().all(f32::is_finite)
        {
            return Err(SaltError::InvalidInput("Invalid page transform".into()));
        }
        Ok(Self {
            geometry,
            origin,
            scale,
        })
    }

    pub fn fit(
        geometry: PageGeometry,
        viewport: [f32; 2],
        pan: [f32; 2],
        zoom: f32,
    ) -> SaltResult<Self> {
        if !viewport
            .into_iter()
            .all(|value| value.is_finite() && value > 0.0)
        {
            return Err(SaltError::InvalidInput("Invalid page viewport".into()));
        }
        let [width, height] = viewport;
        let scale = (width / geometry.logical_width).min(height / geometry.logical_height) * zoom;
        let origin = [
            (width - scale * geometry.logical_width) * 0.5 + pan[0],
            (height - scale * geometry.logical_height) * 0.5 + pan[1],
        ];
        Self::new(geometry, origin, scale)
    }

    pub fn pdf_to_normalized(self, [x, y]: [f32; 2]) -> [f32; 2] {
        let [x0, y0, x1, y1] = self.geometry.crop_box;
        let u = (x - x0) / (x1 - x0);
        let v = (y - y0) / (y1 - y0);
        match self.geometry.rotation_deg {
            0 => [u, 1.0 - v],
            90 => [v, u],
            180 => [1.0 - u, v],
            270 => [1.0 - v, 1.0 - u],
            _ => unreachable!(),
        }
    }

    pub fn normalized_to_pdf(self, [x, y]: [f32; 2]) -> [f32; 2] {
        let [u, v] = match self.geometry.rotation_deg {
            0 => [x, 1.0 - y],
            90 => [y, x],
            180 => [1.0 - x, y],
            270 => [1.0 - y, 1.0 - x],
            _ => unreachable!(),
        };
        let [x0, y0, x1, y1] = self.geometry.crop_box;
        [x0 + u * (x1 - x0), y0 + v * (y1 - y0)]
    }

    pub fn normalized_to_logical(self, [x, y]: [f32; 2]) -> [f32; 2] {
        [
            x * self.geometry.logical_width,
            y * self.geometry.logical_height,
        ]
    }

    pub fn logical_to_normalized(self, [x, y]: [f32; 2]) -> [f32; 2] {
        [
            x / self.geometry.logical_width,
            y / self.geometry.logical_height,
        ]
    }

    pub fn logical_to_screen(self, [x, y]: [f32; 2]) -> [f32; 2] {
        [
            self.origin[0] + self.scale * x,
            self.origin[1] + self.scale * y,
        ]
    }

    pub fn screen_to_logical(self, [x, y]: [f32; 2]) -> [f32; 2] {
        [
            (x - self.origin[0]) / self.scale,
            (y - self.origin[1]) / self.scale,
        ]
    }

    pub fn normalized_to_screen(self, point: [f32; 2]) -> [f32; 2] {
        self.logical_to_screen(self.normalized_to_logical(point))
    }

    pub fn screen_to_normalized(self, point: [f32; 2]) -> [f32; 2] {
        self.logical_to_normalized(self.screen_to_logical(point))
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MaterialAnchorDetail {
    pub schema_version: u32,
    pub kind: AnchorKind,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub extractor_version: Option<u32>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub paragraph_hash: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub rect: Option<NormalizedRect>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub geometry: Option<PageGeometry>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReaderCapabilities {
    pub can_render: bool,
    /// Text extraction is available on demand and can report no text on an individual page.
    pub can_read_text: bool,
    pub can_search_text: bool,
}

#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReaderSession {
    pub session_id: String,
    pub owner_page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub page_count: u32,
    pub render_path: String,
    pub capabilities: ReaderCapabilities,
    pub source_status: MaterialSourceStatus,
    pub expected_hash_mismatch: bool,
}

impl fmt::Debug for ReaderSession {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("ReaderSession")
            .field("session_id", &self.session_id)
            .field("material_id", &self.material_id)
            .field("page_count", &self.page_count)
            .field("source_status", &self.source_status)
            .finish_non_exhaustive()
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct ReaderViewportPrefs {
    pub page_index: u32,
    pub zoom: f32,
    pub center_x: f32,
    pub center_y: f32,
}

impl Default for ReaderViewportPrefs {
    fn default() -> Self {
        Self {
            page_index: 0,
            zoom: 1.0,
            center_x: 0.5,
            center_y: 0.5,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ReaderBookmark {
    pub page_index: u32,
    pub label: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct NamedPageRange {
    pub name: String,
    pub ranges: Vec<PageRange>,
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct ReaderPrefs {
    pub viewport: ReaderViewportPrefs,
    pub bookmarks: Vec<ReaderBookmark>,
    pub named_ranges: Vec<NamedPageRange>,
}

impl ReaderPrefs {
    pub fn validated(mut self, page_count: u32) -> SaltResult<Self> {
        let viewport = &mut self.viewport;
        if page_count == 0
            || ![viewport.zoom, viewport.center_x, viewport.center_y]
                .into_iter()
                .all(f32::is_finite)
        {
            return Err(SaltError::InvalidInput("Invalid reader viewport".into()));
        }
        viewport.page_index = viewport.page_index.min(page_count - 1);
        viewport.zoom = viewport.zoom.clamp(1.0, 8.0);
        viewport.center_x = viewport.center_x.clamp(0.0, 1.0);
        viewport.center_y = viewport.center_y.clamp(0.0, 1.0);

        for bookmark in &mut self.bookmarks {
            if bookmark.page_index >= page_count {
                return Err(SaltError::InvalidInput(
                    "Bookmark page is outside the PDF".into(),
                ));
            }
            bookmark.label = reader_label(&bookmark.label, true)?;
        }
        for named in &mut self.named_ranges {
            named.name = reader_label(&named.name, false)?;
            if named.ranges.is_empty() {
                return Err(SaltError::InvalidInput("Named page range is empty".into()));
            }
            named.ranges = normalize_page_ranges(&named.ranges, Some(page_count))?;
        }
        Ok(self)
    }
}

fn reader_label(value: &str, allow_empty: bool) -> SaltResult<String> {
    if value.chars().any(char::is_control) || (!allow_empty && value.trim().is_empty()) {
        return Err(SaltError::InvalidInput("Invalid reader label".into()));
    }
    Ok(value.trim().to_owned())
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PdfPageReadResult {
    pub session_id: String,
    pub page_index: u32,
    pub page_text: PdfPageText,
    pub geometry: PageGeometry,
    pub highlight_count: u32,
    pub annotation_count: u32,
    pub ink_stroke_count: u32,
    pub extractor_version: u32,
    pub paragraph_hashes: std::collections::BTreeMap<String, String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PdfSearchHit {
    pub page_index: u32,
    pub paragraph_id: String,
    /// Unicode scalar offset of the first match in the page text.
    pub char_offset: u32,
    pub excerpt: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PdfSearchProgress {
    pub page_index: u32,
    pub pages_searched: u32,
    pub page_count: u32,
    pub hit_count: usize,
    pub unextractable_page_count: usize,
    pub skipped_budget_page_count: usize,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PdfSearchResult {
    pub session_id: String,
    pub hits: Vec<PdfSearchHit>,
    pub pages_searched: u32,
    pub unextractable_pages: Vec<u32>,
    pub skipped_budget_pages: Vec<u32>,
    pub next_page_index: Option<u32>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ParsedMaterialLink {
    pub material_id: String,
    pub ref_id: Option<String>,
    /// Offset of the opening bracket in Unicode scalar values from the start of Markdown.
    pub char_offset: usize,
}

/// Returns one entry per inline occurrence, retaining the original encoding of each ID.
pub fn parse_material_links(markdown: &str) -> Vec<ParsedMaterialLink> {
    let mut links = Vec::new();
    let mut image_depth = 0;
    let mut last_byte = 0;
    let mut char_offset = 0;
    for (event, range) in Parser::new(markdown).into_offset_iter() {
        match event {
            Event::Start(Tag::Image { .. }) => image_depth += 1,
            Event::End(TagEnd::Image) => image_depth -= 1,
            // The inline parser borrows literal destinations and allocates when resolving
            // escapes or entities. Only a literal destination can express this scheme.
            Event::Start(Tag::Link {
                link_type: LinkType::Inline,
                dest_url: CowStr::Borrowed(destination),
                ..
            }) if image_depth == 0 => {
                if let Some((material_id, ref_id)) = parse_material_destination(destination) {
                    char_offset += markdown[last_byte..range.start].chars().count();
                    last_byte = range.start;
                    links.push(ParsedMaterialLink {
                        material_id,
                        ref_id,
                        char_offset,
                    });
                }
            }
            _ => {}
        }
    }
    links
}

fn parse_material_destination(destination: &str) -> Option<(String, Option<String>)> {
    const SCHEME: &str = "salt-material://";
    let (scheme, target) = destination.split_at_checked(SCHEME.len())?;
    if !scheme.eq_ignore_ascii_case(SCHEME) {
        return None;
    }
    let (material, reference) = match target.split_once('?') {
        Some((material, params)) => (material, Some(params.strip_prefix("ref=")?)),
        None => (target, None),
    };
    if !valid_link_id(material) || reference.is_some_and(|id| !valid_link_id(id)) {
        return None;
    }
    Some((material.to_owned(), reference.map(str::to_owned)))
}

fn valid_link_id(id: &str) -> bool {
    if id.is_empty()
        || id.chars().any(|ch| {
            ch.is_whitespace()
                || ch.is_control()
                || matches!(
                    ch,
                    '/' | '\\' | '#' | '?' | '&' | '=' | ':' | '<' | '>' | '(' | ')'
                )
        })
    {
        return false;
    }

    if !id.contains('%') {
        return true;
    }

    let mut decoded = Vec::with_capacity(id.len());
    let mut bytes = id.bytes();
    while let Some(byte) = bytes.next() {
        let byte = if byte == b'%' {
            let Some(high) = bytes.next().and_then(|b| char::from(b).to_digit(16)) else {
                return false;
            };
            let Some(low) = bytes.next().and_then(|b| char::from(b).to_digit(16)) else {
                return false;
            };
            (high * 16 + low) as u8
        } else {
            byte
        };
        decoded.push(byte);
    }
    // Decode only for validation. Encoded separators and literal percent signs stay encoded.
    std::str::from_utf8(&decoded)
        .is_ok_and(|value| !value.trim().is_empty() && !value.chars().any(char::is_control))
}

pub const MAX_PDF_EXCERPT_CHARS: usize = 360;
pub const MAX_PDF_INK_POINTS: usize = 4096;
pub const MAX_PDF_INK_BATCH: usize = 64;
const MAX_MANUAL_FLASHCARDS: usize = 64;

pub fn validate_study_id(value: &str) -> SaltResult<()> {
    if value.is_empty()
        || value.len() > 128
        || !value
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_'))
    {
        return Err(SaltError::InvalidInput("Invalid study ID".into()));
    }
    Ok(())
}

fn study_text(value: &str, max: usize, required: bool, multiline: bool) -> SaltResult<()> {
    if (required && value.trim().is_empty())
        || value.chars().count() > max
        || value
            .chars()
            .any(|ch| ch.is_control() && !(multiline && matches!(ch, '\n' | '\r' | '\t')))
    {
        return Err(SaltError::InvalidInput(format!(
            "Invalid study text (limit {max} characters)"
        )));
    }
    Ok(())
}

pub fn pdf_paragraph_hash(text: &str) -> String {
    crate::sha256_hex(
        text.split_whitespace()
            .collect::<Vec<_>>()
            .join(" ")
            .as_bytes(),
    )
}

pub fn pdf_excerpt_matches(text: &str, excerpt: &str) -> bool {
    !excerpt.trim().is_empty() && text.contains(excerpt.trim())
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PdfAnnotationKind {
    ParagraphHighlight,
    RegionBox,
    StickyNote,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PdfAnnotationRecord {
    pub annotation_id: String,
    pub ref_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub page_index: u32,
    #[serde(default)]
    pub paragraph_id: String,
    pub kind: PdfAnnotationKind,
    pub color_argb: u32,
    pub note_text: String,
    pub anchor_detail: Option<MaterialAnchorDetail>,
    pub excerpt: String,
    pub created_at_utc: i64,
    pub updated_at_utc: i64,
    pub deleted: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case", deny_unknown_fields)]
pub enum PdfAnchorInput {
    Paragraph {
        page_index: u32,
        paragraph_id: String,
        excerpt: String,
        extractor_version: u32,
        paragraph_hash: String,
    },
    Region {
        page_index: u32,
        rect: NormalizedRect,
        geometry: PageGeometry,
        label: Option<String>,
    },
    Page {
        page_index: u32,
        label: Option<String>,
    },
    ExistingRef {
        ref_id: String,
    },
}

impl PdfAnchorInput {
    pub fn page_index(&self) -> Option<u32> {
        match self {
            Self::Paragraph { page_index, .. }
            | Self::Region { page_index, .. }
            | Self::Page { page_index, .. } => Some(*page_index),
            Self::ExistingRef { .. } => None,
        }
    }

    pub fn validate(&self) -> SaltResult<()> {
        match self {
            Self::Paragraph {
                paragraph_id,
                excerpt,
                extractor_version,
                paragraph_hash,
                ..
            } => {
                validate_study_id(paragraph_id)?;
                study_text(excerpt, MAX_PDF_EXCERPT_CHARS, true, true)?;
                if *extractor_version == 0
                    || paragraph_hash.len() != 64
                    || !paragraph_hash.bytes().all(|byte| byte.is_ascii_hexdigit())
                {
                    return Err(SaltError::InvalidInput(
                        "Invalid paragraph version or hash".into(),
                    ));
                }
            }
            Self::Region {
                rect,
                geometry,
                label,
                ..
            } => {
                rect.validate()?;
                geometry.validate()?;
                study_text(
                    label.as_deref().unwrap_or_default(),
                    MAX_PDF_EXCERPT_CHARS,
                    false,
                    false,
                )?;
            }
            Self::Page { label, .. } => {
                study_text(
                    label.as_deref().unwrap_or_default(),
                    MAX_PDF_EXCERPT_CHARS,
                    false,
                    false,
                )?;
            }
            Self::ExistingRef { ref_id } => validate_study_id(ref_id)?,
        }
        Ok(())
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "action", rename_all = "snake_case", deny_unknown_fields)]
pub enum ApplyPdfAnnotationRequest {
    Create {
        annotation_id: Option<String>,
        anchor: PdfAnchorInput,
        kind: PdfAnnotationKind,
        color_argb: u32,
        note_text: String,
    },
    Update {
        annotation_id: String,
        color_argb: Option<u32>,
        note_text: Option<String>,
    },
    Delete {
        annotation_id: String,
    },
    RestoreAsCopy {
        from_annotation_id: String,
        new_annotation_id: Option<String>,
    },
}

impl ApplyPdfAnnotationRequest {
    pub fn validate(&self) -> SaltResult<()> {
        let validate_note = |note| study_text(note, 8000, false, true);
        match self {
            Self::Create {
                annotation_id,
                anchor,
                note_text,
                ..
            } => {
                if let Some(id) = annotation_id {
                    validate_study_id(id)?;
                }
                anchor.validate()?;
                validate_note(note_text)
            }
            Self::Update {
                annotation_id,
                color_argb,
                note_text,
            } => {
                validate_study_id(annotation_id)?;
                if color_argb.is_none() && note_text.is_none() {
                    return Err(SaltError::InvalidInput(
                        "No annotation changes were supplied".into(),
                    ));
                }
                validate_note(note_text.as_deref().unwrap_or_default())
            }
            Self::Delete { annotation_id } => validate_study_id(annotation_id),
            Self::RestoreAsCopy {
                from_annotation_id,
                new_annotation_id,
            } => {
                validate_study_id(from_annotation_id)?;
                if let Some(id) = new_annotation_id {
                    validate_study_id(id)?;
                }
                Ok(())
            }
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PdfInkPoint {
    pub x: f32,
    pub y: f32,
    pub pressure: f32,
    pub dt_ms: u16,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PdfInkStrokeInput {
    pub stroke_id: String,
    pub brush_kind: String,
    pub color_argb: u32,
    pub base_width: f32,
    pub coord_version: u32,
    pub points: Vec<PdfInkPoint>,
}

impl PdfInkStrokeInput {
    pub fn validate(&self, geometry: PageGeometry) -> SaltResult<crate::BrushKind> {
        validate_study_id(&self.stroke_id)?;
        if self.coord_version != geometry.coord_version
            || !(0.0 < self.base_width && self.base_width <= PAGE_LOGICAL_LONG_EDGE)
            || !(1..=MAX_PDF_INK_POINTS).contains(&self.points.len())
            || self.points.iter().any(|point| {
                !geometry.contains_logical(point.x, point.y)
                    || !(0.0..=1.0).contains(&point.pressure)
            })
        {
            return Err(SaltError::InvalidInput("Invalid PDF ink stroke".into()));
        }
        match self.brush_kind.as_str() {
            "pen" => Ok(crate::BrushKind::Pen),
            "highlighter" => Ok(crate::BrushKind::Highlighter),
            _ => Err(SaltError::InvalidInput("Invalid PDF ink brush".into())),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct PdfInkStrokeDto {
    pub stroke_id: String,
    pub brush_kind: String,
    pub color_argb: u32,
    pub base_width: f32,
    pub coord_version: u32,
    pub points: Vec<PdfInkPoint>,
    pub created_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ErasePdfInkRequest {
    #[serde(default)]
    pub stroke_ids: Vec<String>,
    pub x: Option<f32>,
    pub y: Option<f32>,
    pub radius: Option<f32>,
}

impl ErasePdfInkRequest {
    pub fn validate(&self, geometry: PageGeometry) -> SaltResult<Option<(f32, f32, f32)>> {
        if self.stroke_ids.len() > MAX_PDF_INK_BATCH {
            return Err(SaltError::InvalidInput(
                "Too many stroke IDs to erase".into(),
            ));
        }
        for id in &self.stroke_ids {
            validate_study_id(id)?;
        }
        match (self.x, self.y, self.radius) {
            (Some(x), Some(y), Some(radius))
                if geometry.contains_logical(x, y)
                    && 0.0 < radius
                    && radius <= PAGE_LOGICAL_LONG_EDGE =>
            {
                Ok(Some((x, y, radius)))
            }
            (None, None, None) if !self.stroke_ids.is_empty() => Ok(None),
            _ => Err(SaltError::InvalidInput("Invalid PDF ink eraser".into())),
        }
    }
}

#[derive(Debug, Default, Clone, PartialEq, Serialize, Deserialize)]
pub struct PdfPageOverlayDto {
    pub session_id: String,
    pub page_index: u32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub geometry: Option<PageGeometry>,
    pub annotations: Vec<PdfAnnotationRecord>,
    pub strokes: Vec<PdfInkStrokeDto>,
    pub highlight_count: u32,
    pub annotation_count: u32,
    pub ink_stroke_count: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CreateMaterialCitationRequest {
    pub anchor: PdfAnchorInput,
    pub custom_label: Option<String>,
}

impl CreateMaterialCitationRequest {
    pub fn validate(&self) -> SaltResult<()> {
        self.anchor.validate()?;
        if let Some(label) = &self.custom_label {
            study_text(label, MAX_PDF_EXCERPT_CHARS, true, false)?;
        }
        Ok(())
    }
}

pub fn material_citation_markdown(
    source: &crate::MaterialSourceRef,
    label: Option<&str>,
) -> String {
    let label = label
        .map(|label| {
            let mut escaped = String::new();
            for ch in label.trim().chars() {
                if ch.is_ascii_punctuation() {
                    escaped.push('\\');
                }
                escaped.push(ch);
            }
            escaped
        })
        .unwrap_or_else(|| format!("p.{}", u64::from(source.page_index) + 1));
    format!(
        "[{label}](salt-material://{}?ref={})",
        source.material_id, source.ref_id
    )
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct MaterialCitationResult {
    pub ref_id: String,
    pub markdown_link: String,
    pub source_ref: crate::MaterialSourceRef,
    pub anchor_detail: MaterialAnchorDetail,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ManualFlashcardInput {
    pub front: String,
    pub back: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CommitMaterialExcerptRequest {
    pub anchor: PdfAnchorInput,
    pub create_excerpt_doc: bool,
    pub excerpt_title: Option<String>,
    pub excerpt_body_markdown: Option<String>,
    #[serde(default)]
    pub flashcards: Vec<ManualFlashcardInput>,
}

impl CommitMaterialExcerptRequest {
    pub fn validate(&self) -> SaltResult<()> {
        self.anchor.validate()?;
        if self.flashcards.len() > MAX_MANUAL_FLASHCARDS
            || (!self.create_excerpt_doc && self.flashcards.is_empty())
        {
            return Err(SaltError::InvalidInput(
                "Invalid number of study outputs".into(),
            ));
        }
        if let Some(title) = &self.excerpt_title {
            study_text(title, 160, true, false)?;
        }
        if let Some(body) = &self.excerpt_body_markdown {
            study_text(body, 12_000, false, true)?;
        }
        for card in &self.flashcards {
            study_text(&card.front, 2_000, true, true)?;
            study_text(&card.back, 4_000, true, true)?;
        }
        Ok(())
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StudyCommitReceipt {
    pub operation_id: String,
    pub content_fingerprint: String,
    pub page_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub doc_id: Option<String>,
    pub card_ids: Vec<String>,
    pub source_ref_ids: Vec<String>,
    pub annotation_ids: Vec<String>,
    pub recall_attempt_id: Option<String>,
    pub committed_at_utc: i64,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StudyCommitResult {
    pub receipt: StudyCommitReceipt,
    pub index_refresh_pending: bool,
    pub index_refresh_error: Option<String>,
}

#[derive(Debug, Default, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct MaterialLinkedCounts {
    pub note_count: u32,
    pub card_count: u32,
    pub annotation_count: u32,
    pub ink_page_count: u32,
    pub recall_count: u32,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn page_ranges_sort_merge_overlaps_and_preserve_adjacent_segments() {
        let range = |start_page, end_page| PageRange {
            start_page,
            end_page,
        };
        assert_eq!(
            normalize_page_ranges(
                &[
                    range(8, 8),
                    range(2, 5),
                    range(0, 2),
                    range(2, 5),
                    range(6, 7)
                ],
                Some(9),
            )
            .unwrap(),
            [range(0, 5), range(6, 7), range(8, 8)],
        );
        assert_eq!(normalize_page_ranges(&[], Some(0)).unwrap(), []);
        assert!(normalize_page_ranges(&[range(1, 0)], None).is_err());
        assert!(normalize_page_ranges(&[range(0, 0)], Some(0)).is_err());
        assert!(normalize_page_ranges(&[range(8, 9)], Some(9)).is_err());
        assert_eq!(
            normalize_page_ranges(&[range(u32::MAX, u32::MAX)], None).unwrap(),
            [range(u32::MAX, u32::MAX)],
        );
    }

    #[test]
    fn normalized_rect_rejects_non_finite_empty_and_out_of_bounds() {
        let full = NormalizedRect {
            x0: 0.0,
            y0: 0.0,
            x1: 1.0,
            y1: 1.0,
        };
        full.validate().unwrap();
        for rect in [
            NormalizedRect { x0: -0.01, ..full },
            NormalizedRect { y1: 1.01, ..full },
            NormalizedRect { x0: 1.0, ..full },
            NormalizedRect { y1: 0.0, ..full },
            NormalizedRect {
                x1: f32::INFINITY,
                ..full
            },
            NormalizedRect {
                y0: f32::NAN,
                ..full
            },
        ] {
            assert!(rect.validate().is_err());
        }
    }

    #[test]
    fn transforms_map_the_rotated_crop_corners_and_round_trip_interiors() {
        let pdf_corners = [[110.0, 820.0], [510.0, 820.0], [510.0, 20.0], [110.0, 20.0]];
        let normalized_corners = [[0.0, 0.0], [1.0, 0.0], [1.0, 1.0], [0.0, 1.0]];
        for (rotation, corner_shift, dimensions) in [
            (0, 0, [400.0, 800.0]),
            (90, 1, [800.0, 400.0]),
            (180, 2, [400.0, 800.0]),
            (270, 3, [800.0, 400.0]),
        ] {
            let geometry =
                PageGeometry::from_crop_box([110.0, 20.0, 510.0, 820.0], rotation).unwrap();
            assert_eq!(geometry.coord_version, 1);
            assert_eq!([geometry.width_pts, geometry.height_pts], dimensions);
            assert_eq!(
                [geometry.logical_width, geometry.logical_height],
                dimensions.map(|x| x * 2.0)
            );
            assert_eq!(geometry.aspect_ratio, dimensions[0] / dimensions[1]);

            let transform =
                PageTransform::fit(geometry, [1000.0, 800.0], [20.0, -10.0], 1.5).unwrap();
            for (index, pdf) in pdf_corners.into_iter().enumerate() {
                let normalized = normalized_corners[(index + corner_shift) % 4];
                assert_eq!(normalized, transform.pdf_to_normalized(pdf));
                assert_eq!(pdf, transform.normalized_to_pdf(normalized));
            }

            let point = [0.27, 0.64];
            let from_screen = transform.screen_to_normalized(transform.normalized_to_screen(point));
            let from_pdf = transform.pdf_to_normalized(transform.normalized_to_pdf(point));
            for (actual, expected) in from_screen
                .into_iter()
                .chain(from_pdf)
                .zip(point.into_iter().cycle())
            {
                assert!((actual - expected).abs() < 0.00001);
            }
        }
    }

    #[test]
    fn fitting_centers_and_pans_the_page_with_one_scale() {
        let geometry = PageGeometry::from_crop_box([0.0, 0.0, 400.0, 800.0], 0).unwrap();
        let transform = PageTransform::fit(geometry, [800.0, 800.0], [20.0, -10.0], 1.0).unwrap();
        assert_eq!(transform.normalized_to_screen([0.0, 0.0]), [220.0, -10.0]);
        assert_eq!(transform.normalized_to_screen([1.0, 1.0]), [620.0, 790.0]);
        assert!(transform.screen_to_normalized([10.0, 400.0])[0] < 0.0);
        assert!(PageTransform::new(geometry, [0.0, 0.0], 0.0).is_err());
        assert!(PageGeometry::from_crop_box([0.0, 0.0, 1.0, 1.0], 45).is_err());
        assert!(PageGeometry::from_crop_box([0.0, 0.0, f32::NAN, 1.0], 0).is_err());
        assert!(PageGeometry::from_crop_box([1.0, 0.0, 1.0, 1.0], 0).is_err());
    }

    #[test]
    fn parses_literal_inline_links_and_returns_unicode_scalar_offsets() {
        let markdown = "中文😀 [**原文**](SaLt-MaTeRiAl://Mat%2f%C3%A9?ref=Ref%252F \"A title\")\n\n[次](<salt-material://中文>) [![](image.png)](salt-material://Third) [](salt-material://empty-label)";
        let links = parse_material_links(markdown);
        assert_eq!(links.len(), 4, "{links:?}");
        assert_eq!(
            links[0],
            ParsedMaterialLink {
                material_id: "Mat%2f%C3%A9".into(),
                ref_id: Some("Ref%252F".into()),
                char_offset: 4,
            }
        );
        assert_eq!(
            links[1],
            ParsedMaterialLink {
                material_id: "中文".into(),
                ref_id: None,
                char_offset: markdown[..markdown.find("[次]").unwrap()].chars().count(),
            }
        );
        assert_eq!(links[2].material_id, "Third");
        assert_eq!(links[3].material_id, "empty-label");
    }

    #[test]
    fn ignores_non_inline_links_and_invalid_destinations() {
        let markdown = r#"
```markdown
[block](salt-material://a)
```

    [indent](salt-material://b)

`[code](salt-material://c)`
![image](salt-material://d)
![desc [nested](salt-material://d2)](picture.png)
<a href="salt-material://e">raw HTML</a>

<div>
[inside HTML](salt-material://html)
</div>

<salt-material://f>
[g][target]
[h](https://salt-material://xyz)
[i](salt-materials://abc)
[j](salt-material://abc?foo=ref)
[k](salt-material://abc?ref=x&ref=y)
[l](salt-material://abc?ref=)
[m](salt-material://abc?ref=x=y)
[n](salt-material://abc/path)
[o](salt-material://abc%zz)
[p](salt-material://abc?ref=%FF)
[q](salt-material://abc?ref=%0A)
[r](salt-material://abc#fragment)
[s](salt&#45;material://abc)
[t](salt-material://&#65;bc)
[u](salt\-material://abc)

[target]: salt-material://target
"#;
        assert_eq!(parse_material_links(markdown), []);
    }
}
