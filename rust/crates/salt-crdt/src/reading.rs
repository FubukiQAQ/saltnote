use super::*;
use crate::workflow::{
    crdt_error, read_json_entry, touch_card_updated_at, write_card_source_refs, write_json_entry,
    write_material_source_ref, write_study_card, write_study_document,
};
use bincode::Options;
use loro::{Container, ValueOrContainer};
use salt_canvas::compress_stroke;
use salt_types::{
    material_citation_markdown, parse_material_links, validate_study_id, AnchorKind,
    ApplyPdfAnnotationRequest, CardMaterialSourceSummary, CommitMaterialExcerptRequest, CreateMaterialCitationRequest,
    ErasePdfInkRequest, MaterialAnchorDetail, MaterialCitationResult, MaterialLinkedCounts,
    PageGeometry, PdfAnchorInput, PdfAnnotationKind, PdfAnnotationRecord, PdfErrorCode,
    PdfInkPoint, PdfInkStrokeDto, PdfInkStrokeInput, PdfPageOverlayDto, RawStrokePoint,
    StudyCommitReceipt, MAX_PDF_INK_BATCH, MAX_PDF_INK_POINTS,
};

const ANCHORS: &str = "material_anchor_details";
const REFS: &str = "material_source_refs";
const ANNOTATIONS: &str = "pdf_annotations";
const INK: &str = "pdf_ink";
const RECEIPTS: &str = "study_receipts";
const CARD_SOURCE_MATERIALS: &str = "card_source_materials";

/// Source identity captured when a reader opens. This is never persisted as study data.
pub struct PdfStudySource {
    pub view: MaterialItemView,
    pub source_hash: String,
    pub page_count: u32,
    pub local_binding: Option<LocalMaterialBinding>,
}

#[derive(Serialize)]
#[serde(rename_all = "snake_case")]
pub enum PdfStudyEdit {
    Annotation(ApplyPdfAnnotationRequest),
    AppendInk(Vec<PdfInkStrokeInput>),
    EraseInk(ErasePdfInkRequest),
    Citation(CreateMaterialCitationRequest),
    Excerpt(CommitMaterialExcerptRequest),
}

impl PdfStudyEdit {
    pub fn anchor(&self) -> Option<&PdfAnchorInput> {
        match self {
            Self::Annotation(ApplyPdfAnnotationRequest::Create { anchor, .. })
            | Self::Citation(CreateMaterialCitationRequest { anchor, .. })
            | Self::Excerpt(CommitMaterialExcerptRequest { anchor, .. }) => Some(anchor),
            _ => None,
        }
    }

    pub fn validate(&self, geometry: Option<PageGeometry>) -> SaltResult<()> {
        let ink_geometry = || {
            let geometry = geometry.ok_or_else(|| invalid("PDF ink requires page geometry"))?;
            geometry.validate()?;
            Ok(geometry)
        };
        match self {
            Self::Annotation(request) => request.validate(),
            Self::Citation(request) => request.validate(),
            Self::Excerpt(request) => request.validate(),
            Self::AppendInk(strokes) => {
                let geometry = ink_geometry()?;
                if !(1..=MAX_PDF_INK_BATCH).contains(&strokes.len()) {
                    return Err(invalid("Invalid PDF ink batch size"));
                }
                let mut ids = std::collections::HashSet::new();
                for stroke in strokes {
                    stroke.validate(geometry)?;
                    if !ids.insert(&stroke.stroke_id) {
                        return Err(invalid("Duplicate PDF stroke ID"));
                    }
                }
                Ok(())
            }
            Self::EraseInk(request) => ink_geometry()
                .and_then(|page| request.validate(page))
                .map(|_| ()),
        }
    }

    fn fingerprint(&self, source: &PdfStudySource, page_index: Option<u32>) -> SaltResult<String> {
        let material = &source.view.material;
        let bytes = serde_json::to_vec(&(
            &material.page_id,
            &material.material_id,
            &source.source_hash,
            page_index,
            self,
        ))
        .map_err(crdt_error)?;
        Ok(sha256_hex(&bytes))
    }
}

#[derive(Serialize, Deserialize)]
struct StoredAnchor {
    material_id: String,
    source_hash: String,
    page_id: String,
    page_index: u32,
    #[serde(flatten)]
    detail: MaterialAnchorDetail,
}

/// The compatible reference and its verified sidecar, if present.
pub struct MaterialSourceAnchor {
    pub source_ref: MaterialSourceRef,
    pub anchor_detail: Option<MaterialAnchorDetail>,
    pub invalid_detail: bool,
}

/// The Vault data needed to index one page's study objects.
#[derive(Debug, Default)]
pub struct PageStudyProjection {
    pub page_id: String,
    pub title: String,
    pub is_private: bool,
    pub deleted: bool,
    pub updated_at_utc: i64,
    pub materials: Vec<StudyMaterial>,
    pub material_source_refs: BTreeMap<String, StudySourceRef>,
    pub material_anchor_details: BTreeMap<String, AnchorKind>,
    pub documents: Vec<StudyDocument>,
    pub cards: Vec<StudyCard>,
    pub card_source_refs: BTreeMap<String, Vec<StudyCardSource>>,
    pub pdf_annotations: Vec<StudyAnnotation>,
    pub pdf_ink: Vec<StudyInkPage>,
    pub recalls: Vec<RecallProjectionSummary>,
}

#[derive(Debug)]
pub struct StudyMaterial {
    pub material_id: String,
    pub kind: MaterialKind,
    pub title: String,
    pub asset_hash: Option<String>,
}

#[derive(Debug)]
pub struct StudySourceRef {
    pub material_id: String,
    pub source_hash: String,
    pub page_index: u32,
    pub paragraph_id: String,
}

#[derive(Debug)]
pub struct StudyDocument {
    pub doc_id: String,
    pub title: String,
    pub body_markdown: String,
    pub updated_at_utc: i64,
}

#[derive(Debug)]
pub struct StudyCard {
    pub card_id: String,
    pub front: String,
    pub archived: bool,
    pub updated_at_utc: i64,
}

#[derive(Debug)]
pub struct StudyCardSource {
    pub material_id: String,
    pub ref_id: String,
}

#[derive(Debug)]
pub struct StudyAnnotation {
    pub annotation_id: String,
    pub ref_id: String,
    pub kind: PdfAnnotationKind,
    pub note_text: String,
    pub updated_at_utc: i64,
}

#[derive(Debug)]
pub struct StudyInkPage {
    pub material_id: String,
    pub source_hash: String,
    pub page_index: u32,
    pub stroke_count: u32,
    pub updated_at_utc: i64,
}

#[derive(Debug)]
pub struct RecallProjectionSummary {
    pub recall_id: String,
    pub material_id: String,
    pub source_hash: String,
    pub page_indices: Vec<u32>,
    pub title: String,
    pub summary: String,
    pub assisted: bool,
    pub adopted_missing_count: u32,
    pub created_card_count: u32,
    pub updated_at_utc: i64,
}

/// Keeps liveness, privacy and study metadata consistent throughout a backlink query.
pub struct StudyProjectionReader<'a> {
    pages: parking_lot::RwLockReadGuard<'a, HashMap<String, PageEntry>>,
}

impl StudyProjectionReader<'_> {
    pub fn page_ids(&self) -> impl Iterator<Item = &str> {
        self.pages.keys().map(String::as_str)
    }

    pub fn page_meta(&self, page_id: &str) -> SaltResult<PageMeta> {
        read_meta_from_doc(self.doc(page_id)?, page_id)
    }

    pub fn page_projection(&self, page_id: &str) -> SaltResult<PageStudyProjection> {
        let doc = self.doc(page_id)?;
        Ok(project_study_page(doc, read_meta_from_doc(doc, page_id)?))
    }

    pub fn material_is_live(&self, page_id: &str, material_id: &str) -> bool {
        self.doc(page_id)
            .is_ok_and(|doc| find_page_material(doc, page_id, material_id, false).is_ok())
    }

    fn doc(&self, page_id: &str) -> SaltResult<&LoroDoc> {
        self.pages
            .get(page_id)
            .map(|entry| &entry.doc)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))
    }
}

fn project_study_page(doc: &LoroDoc, meta: PageMeta) -> PageStudyProjection {
    let mut projection = PageStudyProjection {
        page_id: meta.page_id.clone(),
        title: meta.title.clone(),
        is_private: meta.is_private,
        deleted: meta.is_deleted,
        updated_at_utc: meta.updated_at_utc,
        ..Default::default()
    };
    if meta.is_deleted {
        return projection;
    }

    projection.materials = read_materials_from_doc(doc, &meta.page_id, false)
        .into_iter()
        .map(|material| StudyMaterial {
            material_id: material.material_id,
            kind: material.kind,
            title: material.title,
            asset_hash: material.asset_hash,
        })
        .collect();
    let source_refs = read_json_map::<MaterialSourceRef>(doc, REFS);
    for (ref_id, source) in source_refs {
        if source.page_id != meta.page_id || source.ref_id != ref_id {
            continue;
        }
        let detail = read_anchor_detail(doc, &source);
        if !source.source_hash.is_empty() && !detail.invalid {
            projection
                .material_anchor_details
                .insert(ref_id.clone(), detail.kind(&source));
        }
        projection.material_source_refs.insert(
            ref_id,
            StudySourceRef {
                material_id: source.material_id,
                source_hash: source.source_hash,
                page_index: source.page_index,
                paragraph_id: source.paragraph_id,
            },
        );
    }

    let main_deleted =
        child(&doc.get_map("doc_meta"), MAIN_DOC_ID).is_some_and(|map| deleted(&map));
    projection.documents = read_documents_from_doc(doc, &meta, false)
        .into_iter()
        .filter(|document| document.doc_id != MAIN_DOC_ID || !main_deleted)
        .map(|document| StudyDocument {
            title: if document.title.is_empty() && document.doc_id == MAIN_DOC_ID {
                meta.title.clone()
            } else {
                document.title
            },
            doc_id: document.doc_id,
            body_markdown: document.body_markdown,
            updated_at_utc: document.updated_at_utc,
        })
        .collect();
    projection
        .documents
        .sort_unstable_by(|a, b| a.doc_id.cmp(&b.doc_id));

    let card_times = doc.get_map("card_updated_at");
    projection.cards = read_cards_from_doc(doc)
        .into_iter()
        .filter(|card| card.page_id == meta.page_id)
        .map(|card| StudyCard {
            updated_at_utc: integer(&card_times, &card.card_id).unwrap_or(card.created_at_utc),
            card_id: card.card_id,
            front: card.front,
            archived: card.archived,
        })
        .collect();
    let external = doc.get_map(CARD_SOURCE_MATERIALS);
    for (card_id, refs) in read_json_map::<Vec<String>>(doc, "card_source_refs") {
        let mut seen = std::collections::HashSet::new();
        let sources = refs
            .into_iter()
            .filter_map(|ref_id| {
                if !seen.insert(ref_id.clone()) {
                    return None;
                }
                let material_id = string(&external, &ref_id).or_else(|| {
                    projection
                        .material_source_refs
                        .get(&ref_id)
                        .map(|source| source.material_id.clone())
                })?;
                Some(StudyCardSource {
                    material_id,
                    ref_id,
                })
            })
            .collect();
        projection.card_source_refs.insert(card_id, sources);
    }
    doc.get_map(ANNOTATIONS).for_each(|id, value| {
        if let Some(summary) = into_map(value).and_then(|map| project_annotation(id, &map)) {
            projection.pdf_annotations.push(summary);
        }
    });
    for material in &projection.materials {
        if let Some(ink) = child(&doc.get_map(INK), &material.material_id) {
            ink.for_each(|source_hash, value| {
                if let Some(version) = into_map(value) {
                    version.for_each(|page_index, value| {
                        if let (Ok(page_index), Some(page)) = (page_index.parse(), into_map(value))
                        {
                            if let Some(summary) = project_ink_page(
                                &material.material_id,
                                source_hash,
                                page_index,
                                &page,
                            ) {
                                projection.pdf_ink.push(summary);
                            }
                        }
                    });
                }
            });
        }
    }
    projection.recalls = crate::recall::project_recalls(doc);
    projection
}

fn project_annotation(id: &str, map: &LoroMap) -> Option<StudyAnnotation> {
    if deleted(map) {
        return None;
    }
    Some(StudyAnnotation {
        annotation_id: id.into(),
        ref_id: string(map, "ref_id")?,
        kind: serde_json::from_value(serde_json::Value::String(string(map, "kind")?)).ok()?,
        note_text: string(map, "note").unwrap_or_default(),
        updated_at_utc: integer(map, "updated_at_utc")?,
    })
}

fn project_ink_page(
    material_id: &str,
    source_hash: &str,
    page_index: u32,
    page: &LoroMap,
) -> Option<StudyInkPage> {
    let mut stroke_count = 0u32;
    let mut updated_at_utc = 0;
    // Traverse Loro metadata without reading delta_v1.
    page.for_each(|_, value| {
        if let Some(stroke) = into_map(value) {
            if let Some(created) = integer(&stroke, "created_at_utc") {
                stroke_count += u32::from(!deleted(&stroke));
                updated_at_utc =
                    updated_at_utc.max(integer(&stroke, "updated_at_utc").unwrap_or(created));
            }
        }
    });
    (stroke_count > 0).then(|| StudyInkPage {
        material_id: material_id.into(),
        source_hash: source_hash.into(),
        page_index,
        stroke_count,
        updated_at_utc,
    })
}

impl VaultStore {
    pub fn study_projection_reader(&self) -> StudyProjectionReader<'_> {
        StudyProjectionReader {
            pages: self.pages.read(),
        }
    }

    pub fn get_page_study_projection(&self, page_id: &str) -> SaltResult<PageStudyProjection> {
        self.study_projection_reader().page_projection(page_id)
    }

    pub fn get_card_source_refs(&self, page_id: &str, card_id: &str) -> Vec<MaterialSourceRef> {
        let pages = self.pages.read();
        let Some(entry) = pages.get(page_id) else {
            return Vec::new();
        };
        resolved_card_sources(&pages, page_id, &entry.doc, card_id)
            .into_iter()
            .map(|(anchor, _)| anchor.source_ref)
            .collect()
    }

    pub fn get_card_material_sources(
        &self,
        page_id: &str,
        card_id: &str,
    ) -> Vec<CardMaterialSourceSummary> {
        let pages = self.pages.read();
        let Some(entry) = pages.get(page_id) else {
            return Vec::new();
        };
        if !read_meta_from_doc(&entry.doc, page_id).is_ok_and(|meta| !meta.is_deleted)
            || read_json_entry::<FlashCard>(&entry.doc, "cards", card_id).is_none()
        {
            return Vec::new();
        }
        resolved_card_sources(&pages, page_id, &entry.doc, card_id)
            .into_iter()
            .map(|(anchor, material)| {
                let kind = anchor_kind(&anchor);
                let mut summary = CardMaterialSourceSummary::from(anchor.source_ref);
                summary.anchor_kind = Some(kind);
                summary.material_title = Some(material.title);
                summary
            })
            .collect()
    }

    /// Adds explicit provenance without copying the source excerpt onto the card's page.
    pub fn attach_card_material_sources(
        &self,
        page_id: &str,
        card_id: &str,
        ref_ids: &[String],
    ) -> SaltResult<Vec<CardMaterialSourceSummary>> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        if read_meta_from_doc(&entry.doc, page_id)?.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        if !read_json_entry::<FlashCard>(&entry.doc, "cards", card_id)
            .is_some_and(|card| !card.archived && card.page_id == page_id)
        {
            return Err(invalid("Active flashcard is unavailable"));
        }
        let mut ids = card_ref_ids(&entry.doc, card_id);
        let external = entry.doc.get_map(CARD_SOURCE_MATERIALS);
        let mut added = BTreeMap::new();
        let mut changed = false;
        for ref_id in ref_ids {
            let mut matches = pages
                .iter()
                .filter_map(|(owner, entry)| live_anchor(&entry.doc, owner, ref_id, None));
            let (anchor, _) = matches
                .next()
                .filter(|_| matches.next().is_none())
                .ok_or_else(|| invalid("Material source reference is unavailable or ambiguous"))?;
            if !ids.contains(ref_id) {
                ids.push(ref_id.clone());
                changed = true;
            }
            let source = anchor.source_ref;
            if source.page_id != page_id
                && string(&external, ref_id).as_deref() != Some(source.material_id.as_str())
            {
                added.insert(source.ref_id, source.material_id);
                changed = true;
            }
        }
        if changed {
            let entry = pages
                .get_mut(page_id)
                .expect("page exists under write lock");
            self.commit_page_edit(page_id, entry, |doc| {
                for (ref_id, material_id) in &added {
                    doc.get_map(CARD_SOURCE_MATERIALS)
                        .insert(ref_id, material_id.as_str())
                        .map_err(crdt_error)?;
                }
                write_card_source_refs(doc, card_id, &ids)?;
                touch_card_updated_at(doc, card_id)
            })?;
            self.emit_cards_updated(page_id, entry);
        }
        drop(pages);
        Ok(self.get_card_material_sources(page_id, card_id))
    }

    pub fn find_pdf_study_receipt(
        &self,
        source: &PdfStudySource,
        operation_id: &str,
        page_index: Option<u32>,
        edit: &PdfStudyEdit,
    ) -> SaltResult<Option<StudyCommitReceipt>> {
        validate_study_id(operation_id)?;
        let fingerprint = edit.fingerprint(source, page_index)?;
        let pages = self.pages.read();
        let page_id = &source.view.material.page_id;
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.clone()))?;
        self.validate_pdf_study_source(&entry.doc, source)?;
        lookup_receipt(&pages, operation_id, &fingerprint)
    }

    pub fn commit_pdf_study(
        &self,
        source: &PdfStudySource,
        operation_id: &str,
        page_index: Option<u32>,
        geometry: Option<PageGeometry>,
        edit: PdfStudyEdit,
    ) -> SaltResult<StudyCommitReceipt> {
        let _maintenance = self.maintenance_read()?;
        validate_study_id(operation_id)?;
        edit.validate(geometry)?;
        let material = &source.view.material;
        let page_id = &material.page_id;
        let fingerprint = edit.fingerprint(source, page_index)?;
        let mut pages = self.pages.write();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.clone()))?;
        let mut meta = self.validate_pdf_study_source(&entry.doc, source)?;
        if let Some(receipt) = lookup_receipt(&pages, operation_id, &fingerprint)? {
            return Ok(receipt);
        }
        let entry = pages
            .get_mut(page_id)
            .expect("page exists under write lock");
        let now = now_utc_ms();
        // Derive output IDs from the operation and its full content.
        let id = |prefix: &str, index: usize| {
            let digest =
                sha256_hex(format!("{operation_id}/{fingerprint}/{prefix}/{index}").as_bytes());
            format!("{prefix}_{}", &digest[..32])
        };
        let mut receipt = StudyCommitReceipt {
            operation_id: operation_id.into(),
            content_fingerprint: fingerprint.clone(),
            page_id: page_id.clone(),
            material_id: material.material_id.clone(),
            source_hash: source.source_hash.clone(),
            doc_id: None,
            card_ids: Vec::new(),
            source_ref_ids: Vec::new(),
            annotation_ids: Vec::new(),
            recall_attempt_id: None,
            committed_at_utc: now,
        };
        self.commit_page_edit(page_id, entry, |doc| {
            let anchor =
                |input| resolve_study_anchor(doc, source, page_index, input, id("ref", 0), now);
            let page = || {
                page_index
                    .filter(|page| *page < source.page_count)
                    .ok_or_else(|| invalid("Invalid physical PDF page"))
            };
            let ink_geometry = || geometry.ok_or_else(|| invalid("PDF ink requires page geometry"));
            match edit {
                PdfStudyEdit::Annotation(request) => {
                    let page = page()?;
                    let (annotation_id, ref_id) = match request {
                        ApplyPdfAnnotationRequest::Create {
                            annotation_id,
                            anchor: input,
                            kind,
                            color_argb,
                            note_text,
                        } => {
                            let anchored = anchor(input)?;
                            let kind_matches = match kind {
                                PdfAnnotationKind::ParagraphHighlight => {
                                    anchor_kind(&anchored) == AnchorKind::Paragraph
                                }
                                PdfAnnotationKind::RegionBox => {
                                    anchor_kind(&anchored) == AnchorKind::Region
                                }
                                PdfAnnotationKind::StickyNote => true,
                            };
                            if !kind_matches {
                                return Err(invalid("Annotation kind does not match its anchor"));
                            }
                            let annotation_id =
                                annotation_id.unwrap_or_else(|| id("annotation", 0));
                            let ref_id = anchored.source_ref.ref_id;
                            create_annotation(
                                doc,
                                &annotation_id,
                                &ref_id,
                                kind,
                                color_argb,
                                &note_text,
                                now,
                            )?;
                            (annotation_id, ref_id)
                        }
                        ApplyPdfAnnotationRequest::Update {
                            annotation_id,
                            color_argb,
                            note_text,
                        } => {
                            let (map, record) = find_annotation(doc, source, page, &annotation_id)?;
                            if let Some(color) = color_argb {
                                map.insert("color_argb", i64::from(color))
                                    .map_err(crdt_error)?;
                            }
                            if let Some(text) = note_text {
                                map.ensure_mergeable_text("note")
                                    .map_err(crdt_error)?
                                    .update(&text, UpdateOptions::default())
                                    .map_err(crdt_error)?;
                            }
                            map.insert("updated_at_utc", now).map_err(crdt_error)?;
                            (annotation_id, record.ref_id)
                        }
                        ApplyPdfAnnotationRequest::Delete { annotation_id } => {
                            let (map, record) = find_annotation(doc, source, page, &annotation_id)?;
                            map.insert("deleted", true).map_err(crdt_error)?;
                            map.insert("updated_at_utc", now).map_err(crdt_error)?;
                            (annotation_id, record.ref_id)
                        }
                        ApplyPdfAnnotationRequest::RestoreAsCopy {
                            from_annotation_id,
                            new_annotation_id,
                        } => {
                            let (_, record) =
                                find_annotation(doc, source, page, &from_annotation_id)?;
                            if !record.deleted {
                                return Err(invalid("Only deleted annotations can be restored"));
                            }
                            let annotation_id =
                                new_annotation_id.unwrap_or_else(|| id("annotation", 0));
                            create_annotation(
                                doc,
                                &annotation_id,
                                &record.ref_id,
                                record.kind,
                                record.color_argb,
                                &record.note_text,
                                now,
                            )?;
                            (annotation_id, record.ref_id)
                        }
                    };
                    receipt.annotation_ids.push(annotation_id);
                    receipt.source_ref_ids.push(ref_id);
                }
                PdfStudyEdit::AppendInk(strokes) => {
                    append_ink(doc, source, page()?, ink_geometry()?, strokes, now)?
                }
                PdfStudyEdit::EraseInk(request) => {
                    erase_ink(doc, source, page()?, ink_geometry()?, request, now)?
                }
                PdfStudyEdit::Citation(request) => receipt
                    .source_ref_ids
                    .push(anchor(request.anchor)?.source_ref.ref_id),
                PdfStudyEdit::Excerpt(request) => {
                    let anchored = anchor(request.anchor)?;
                    let source = &anchored.source_ref;
                    receipt.source_ref_ids.push(source.ref_id.clone());
                    if request.create_excerpt_doc {
                        let doc_id = id("doc", 0);
                        let title = request.excerpt_title.unwrap_or_else(|| {
                            format!("Excerpt · p.{}", u64::from(source.page_index) + 1)
                        });
                        let body = request
                            .excerpt_body_markdown
                            .as_deref()
                            .unwrap_or(&source.excerpt)
                            .trim_end();
                        let link = material_citation_markdown(source, None);
                        let markdown = if body.trim().is_empty() {
                            link
                        } else {
                            format!("{link}\n\n{body}")
                        };
                        write_study_document(doc, &meta, &doc_id, &title, &markdown, now)?;
                        receipt.doc_id = Some(doc_id);
                    }
                    for (index, input) in request.flashcards.into_iter().enumerate() {
                        let card_id = id("card", index);
                        let card = FlashCard {
                            card_id: card_id.clone(),
                            page_id: page_id.clone(),
                            anchor_halo_id: None,
                            front: input.front,
                            back: input.back,
                            created_at_utc: now,
                            archived: false,
                            card_kind: String::new(),
                            hint_text: None,
                            misconception_note: None,
                        };
                        write_study_card(doc, &card)?;
                        write_card_source_refs(doc, &card_id, &receipt.source_ref_ids)?;
                        receipt.card_ids.push(card_id);
                    }
                }
            }
            write_json_entry(doc, RECEIPTS, operation_id, &receipt)
        })?;
        if receipt.doc_id.is_some() {
            meta.updated_at_utc = read_meta_from_doc(&entry.doc, page_id)?.updated_at_utc;
            let documents = read_documents_from_doc(&entry.doc, &meta, false);
            let projected = render_page_documents_markdown(&documents);
            if let Ok(file) =
                self.project_markdown_file(&meta, &projected, entry.markdown_file.as_deref())
            {
                entry.markdown_file = Some(file);
            }
            let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
                page_id: page_id.clone(),
                meta,
                body_markdown: combine_documents_for_search(&documents),
            });
        }
        if !receipt.card_ids.is_empty() {
            let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
                page_id: page_id.clone(),
                cards: read_cards_from_doc(&entry.doc),
                review_logs: read_review_logs_from_doc(&entry.doc),
            });
        }
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: page_id.clone(),
            material_id: Some(material.material_id.clone()),
        });
        Ok(receipt)
    }

    fn validate_pdf_study_source(
        &self,
        doc: &LoroDoc,
        source: &PdfStudySource,
    ) -> SaltResult<PageMeta> {
        let expected = &source.view.material;
        let meta = read_meta_from_doc(doc, &expected.page_id)?;
        if meta.is_deleted {
            return Err(SaltError::PageNotFound(expected.page_id.clone()));
        }
        let material = find_page_material(doc, &expected.page_id, &expected.material_id, false)?;
        if source.view.page_is_private != meta.is_private {
            return Err(SaltError::PrivacyBlocked {
                endpoint: "vault".into(),
                reason: "The source page privacy changed during reading".into(),
            });
        }
        let changed = material.kind != MaterialKind::Pdf
            || material.storage_mode != expected.storage_mode
            || material.asset_rel_path != expected.asset_rel_path
            || material.asset_hash != expected.asset_hash
            || match material.storage_mode {
                MaterialStorageMode::VaultAsset => {
                    material.asset_hash.as_deref() != Some(&source.source_hash)
                }
                MaterialStorageMode::LocalLink => {
                    let bindings = self.load_material_links()?;
                    bindings.get(&material.material_id) != source.local_binding.as_ref()
                        || source.local_binding.is_none()
                }
            };
        if changed {
            return Err(PdfErrorCode::SourceVersionChanged
                .error("The PDF binding or source version changed"));
        }
        Ok(meta)
    }

    pub fn resolve_material_source_anchor(
        &self,
        material_id: &str,
        ref_id: &str,
    ) -> SaltResult<Option<MaterialSourceAnchor>> {
        let pages = self.pages.read();
        Ok(pages.iter().find_map(|(page_id, entry)| {
            let anchor = read_anchor(&entry.doc, ref_id)?;
            (anchor.source_ref.material_id == material_id && anchor.source_ref.page_id == *page_id)
                .then_some(anchor)
        }))
    }

    pub fn get_material_source_note(&self, page_id: &str, ref_id: &str) -> Option<String> {
        let pages = self.pages.read();
        let entry = pages.get(page_id)?;
        if read_meta_from_doc(&entry.doc, page_id).ok()?.is_deleted {
            return None;
        }
        let mut latest: Option<(i64, String, String)> = None;
        entry.doc.get_map(ANNOTATIONS).for_each(|id, value| {
            let Some(map) = into_map(value).filter(|map| !deleted(map)) else {
                return;
            };
            if string(&map, "ref_id").as_deref() != Some(ref_id) {
                return;
            }
            let updated = integer(&map, "updated_at_utc").unwrap_or_default();
            if latest.as_ref().is_some_and(|(time, key, _)| (updated, id) <= (*time, key.as_str())) {
                return;
            }
            if let Some(note) = string(&map, "note").filter(|text| !text.trim().is_empty()) {
                latest = Some((updated, id.into(), note));
            }
        });
        latest.map(|(_, _, note)| note)
    }

    pub fn get_pdf_study_citation(
        &self,
        receipt: &StudyCommitReceipt,
        custom_label: Option<&str>,
    ) -> SaltResult<MaterialCitationResult> {
        let ref_id = receipt
            .source_ref_ids
            .first()
            .ok_or_else(|| invalid("Citation has no reference"))?;
        let anchored = self
            .resolve_material_source_anchor(&receipt.material_id, ref_id)?
            .filter(|anchor| {
                anchor.source_ref.page_id == receipt.page_id
                    && anchor.source_ref.source_hash == receipt.source_hash
                    && !anchor.invalid_detail
            })
            .ok_or_else(|| invalid("Citation reference is unavailable"))?;
        let kind = anchor_kind(&anchored);
        let source_ref = anchored.source_ref;
        let anchor_detail = anchored.anchor_detail.unwrap_or_else(|| empty_detail(kind));
        Ok(MaterialCitationResult {
            ref_id: ref_id.clone(),
            markdown_link: material_citation_markdown(&source_ref, custom_label),
            source_ref,
            anchor_detail,
        })
    }

    pub fn get_pdf_page_overlay(
        &self,
        owner_page_id: &str,
        material_id: &str,
        source_hash: &str,
        page_index: u32,
    ) -> SaltResult<PdfPageOverlayDto> {
        self.project_pdf_page_overlay(owner_page_id, material_id, source_hash, page_index, true)
    }

    pub fn get_pdf_page_mark_counts(
        &self,
        owner_page_id: &str,
        material_id: &str,
        source_hash: &str,
        page_index: u32,
    ) -> SaltResult<(u32, u32, u32)> {
        let overlay = self.project_pdf_page_overlay(
            owner_page_id,
            material_id,
            source_hash,
            page_index,
            false,
        )?;
        Ok((
            overlay.highlight_count,
            overlay.annotation_count,
            overlay.ink_stroke_count,
        ))
    }

    fn project_pdf_page_overlay(
        &self,
        owner_page_id: &str,
        material_id: &str,
        source_hash: &str,
        page_index: u32,
        include_records: bool,
    ) -> SaltResult<PdfPageOverlayDto> {
        let pages = self.pages.read();
        let entry = pages
            .get(owner_page_id)
            .ok_or_else(|| SaltError::PageNotFound(owner_page_id.into()))?;
        if read_meta_from_doc(&entry.doc, owner_page_id)?.is_deleted {
            return Err(SaltError::PageNotFound(owner_page_id.into()));
        }
        find_page_material(&entry.doc, owner_page_id, material_id, false)?;
        let mut overlay = PdfPageOverlayDto {
            page_index,
            ..Default::default()
        };
        let doc = &entry.doc;
        doc.get_map(ANNOTATIONS).for_each(|id, value| {
            let Some(map) = into_map(value).filter(|map| !deleted(map)) else {
                return;
            };
            if let Some(record) = read_annotation(doc, id, &map, |source| {
                source.page_id == owner_page_id
                    && source.material_id == material_id
                    && source.source_hash == source_hash
                    && source.page_index == page_index
            }) {
                overlay.annotation_count += 1;
                overlay.highlight_count +=
                    u32::from(record.kind == PdfAnnotationKind::ParagraphHighlight);
                if include_records {
                    overlay.annotations.push(record);
                }
            }
        });
        if let Some(ink) = ink_page(doc, material_id, source_hash, page_index) {
            ink.for_each(|id, value| {
                let Some(map) = into_map(value).filter(|map| !deleted(map)) else {
                    return;
                };
                if include_records {
                    if let Some(stroke) = read_stroke(&map).filter(|stroke| stroke.stroke_id == id)
                    {
                        if let Some(dto) = stroke_dto(stroke, &map) {
                            overlay.strokes.push(dto);
                            overlay.ink_stroke_count += 1;
                        }
                    }
                } else if matches!(
                    map.get("delta_v1"),
                    Some(ValueOrContainer::Value(LoroValue::Binary(_)))
                ) {
                    overlay.ink_stroke_count += 1;
                }
            });
        }
        overlay.annotations.sort_by(|a, b| {
            (a.created_at_utc, &a.annotation_id).cmp(&(b.created_at_utc, &b.annotation_id))
        });
        overlay.strokes.sort_by(|a, b| {
            (a.created_at_utc, &a.stroke_id).cmp(&(b.created_at_utc, &b.stroke_id))
        });
        Ok(overlay)
    }

    pub fn count_material_links_on_vault(&self, material_id: &str) -> MaterialLinkedCounts {
        let mut counts = MaterialLinkedCounts::default();
        let pages = self.pages.read();
        let owner = pages.iter().find_map(|(page_id, entry)| {
            find_page_material(&entry.doc, page_id, material_id, false).ok()?;
            read_meta_from_doc(&entry.doc, page_id).ok().filter(|meta| !meta.is_deleted)
        });
        let Some(owner) = owner else { return counts };
        for (page_id, entry) in pages.iter() {
            let doc = &entry.doc;
            let Ok(meta) = read_meta_from_doc(doc, page_id) else {
                continue;
            };
            if meta.is_deleted || (meta.is_private && !owner.is_private) {
                continue;
            }
            let refs = read_json_map::<MaterialSourceRef>(doc, REFS);
            let matches_ref = |id: &str| {
                refs.get(id).is_some_and(|source| {
                    source.material_id == material_id && source.page_id == *page_id
                })
            };
            let notes = read_documents_from_doc(doc, &meta, false);
            counts.note_count += notes
                .iter()
                .filter(|note| {
                    parse_material_links(&note.body_markdown)
                        .iter()
                        .any(|link| link.material_id == material_id)
                })
                .count() as u32;
            counts.card_count += read_cards_from_doc(doc)
                .iter()
                .filter(|card| {
                    !card.archived
                        && resolved_card_sources(&pages, page_id, doc, &card.card_id)
                            .iter().any(|(anchor, _)| anchor.source_ref.material_id == material_id)
                })
                .count() as u32;
            doc.get_map(ANNOTATIONS).for_each(|_, value| {
                if let Some(map) = into_map(value).filter(|map| !deleted(map)) {
                    if string(&map, "ref_id").is_some_and(|id| matches_ref(&id)) {
                        counts.annotation_count += 1;
                    }
                }
            });
            if let Some(material_ink) = child(&doc.get_map(INK), material_id) {
                material_ink.for_each(|_, version| {
                    if let Some(version) = into_map(version) {
                        version.for_each(|_, page| {
                            if let Some(page) = into_map(page) {
                                let mut has_live_ink = false;
                                page.for_each(|_, stroke| {
                                    has_live_ink |=
                                        into_map(stroke).is_some_and(|stroke| !deleted(&stroke));
                                });
                                counts.ink_page_count += u32::from(has_live_ink);
                            }
                        });
                    }
                });
            }
            doc.get_map("recall_records").for_each(|_, record| {
                let json = match record.get_deep_value() {
                    LoroValue::String(value) => serde_json::from_str(&value).ok(),
                    value => serde_json::to_value(value).ok(),
                };
                if json.is_some_and(|value: serde_json::Value| {
                    value["material_id"].as_str() == Some(material_id)
                        && value["deleted"].as_bool() != Some(true)
                }) {
                    counts.recall_count += 1;
                }
            });
        }
        counts
    }
}

fn live_anchor(
    doc: &LoroDoc,
    owner: &str,
    ref_id: &str,
    material_id: Option<&str>,
) -> Option<(MaterialSourceAnchor, PageMaterial)> {
    let anchor = read_anchor(doc, ref_id)?;
    let source = &anchor.source_ref;
    if source.page_id != owner
        || source.source_hash.is_empty()
        || anchor.invalid_detail
        || material_id.is_some_and(|id| id != source.material_id)
        || read_meta_from_doc(doc, owner).ok()?.is_deleted
    {
        return None;
    }
    let material = find_page_material(doc, owner, &source.material_id, false).ok()?;
    Some((anchor, material))
}

fn card_ref_ids(doc: &LoroDoc, card_id: &str) -> Vec<String> {
    read_json_entry(doc, "card_source_refs", card_id).unwrap_or_default()
}

pub(super) fn resolved_card_sources(
    pages: &HashMap<String, PageEntry>,
    page_id: &str,
    doc: &LoroDoc,
    card_id: &str,
) -> Vec<(MaterialSourceAnchor, PageMaterial)> {
    let external = doc.get_map(CARD_SOURCE_MATERIALS);
    let mut seen = std::collections::HashSet::new();
    card_ref_ids(doc, card_id)
        .into_iter()
        .filter_map(|ref_id| {
            if !seen.insert(ref_id.clone()) {
                return None;
            }
            if let Some(material_id) = string(&external, &ref_id) {
                pages.iter().find_map(|(owner, entry)| {
                    live_anchor(&entry.doc, owner, &ref_id, Some(&material_id))
                })
            } else {
                live_anchor(doc, page_id, &ref_id, None)
            }
        })
        .collect()
}

fn invalid(message: &str) -> SaltError {
    SaltError::InvalidInput(message.into())
}

fn lookup_receipt(
    pages: &HashMap<String, PageEntry>,
    operation_id: &str,
    fingerprint: &str,
) -> SaltResult<Option<StudyCommitReceipt>> {
    let mut result = None;
    for entry in pages.values() {
        if let Some(receipt) =
            read_json_entry::<StudyCommitReceipt>(&entry.doc, RECEIPTS, operation_id)
        {
            if receipt.operation_id != operation_id || receipt.content_fingerprint != fingerprint {
                return Err(SaltError::WorkflowConflict(
                    "Study operation ID already has different content".into(),
                ));
            }
            result = Some(receipt);
        }
    }
    Ok(result)
}

fn empty_detail(kind: AnchorKind) -> MaterialAnchorDetail {
    MaterialAnchorDetail {
        schema_version: 1,
        kind,
        extractor_version: None,
        paragraph_hash: None,
        rect: None,
        geometry: None,
    }
}

fn anchor_kind(anchor: &MaterialSourceAnchor) -> AnchorKind {
    effective_anchor_kind(anchor.anchor_detail.as_ref(), &anchor.source_ref)
}

fn effective_anchor_kind(
    detail: Option<&MaterialAnchorDetail>,
    source: &MaterialSourceRef,
) -> AnchorKind {
    detail.map(|detail| detail.kind).unwrap_or_else(|| {
        if source.paragraph_id.is_empty() {
            AnchorKind::Page
        } else {
            AnchorKind::Paragraph
        }
    })
}

struct ReadAnchorDetail {
    detail: Option<MaterialAnchorDetail>,
    invalid: bool,
}

impl ReadAnchorDetail {
    fn kind(&self, source: &MaterialSourceRef) -> AnchorKind {
        effective_anchor_kind(self.detail.as_ref(), source)
    }
}

fn read_anchor(doc: &LoroDoc, ref_id: &str) -> Option<MaterialSourceAnchor> {
    let source: MaterialSourceRef = read_json_entry(doc, REFS, ref_id)?;
    if source.ref_id != ref_id {
        return None;
    }
    let detail = read_anchor_detail(doc, &source);
    Some(MaterialSourceAnchor {
        source_ref: source,
        anchor_detail: detail.detail,
        invalid_detail: detail.invalid,
    })
}

fn read_anchor_detail(doc: &LoroDoc, source: &MaterialSourceRef) -> ReadAnchorDetail {
    let anchor_detail = read_json_entry::<StoredAnchor>(doc, ANCHORS, &source.ref_id)
        .filter(|stored| {
            stored.material_id == source.material_id
                && stored.source_hash == source.source_hash
                && stored.page_id == source.page_id
                && stored.page_index == source.page_index
        })
        .map(|stored| stored.detail)
        .filter(|detail| {
            detail.schema_version == 1
                && match detail.kind {
                    AnchorKind::Paragraph => {
                        !source.paragraph_id.is_empty()
                            && detail.extractor_version.is_some_and(|version| version > 0)
                            && detail.paragraph_hash.as_ref().is_some_and(|hash| {
                                hash.len() == 64 && hash.bytes().all(|b| b.is_ascii_hexdigit())
                            })
                            && detail.rect.is_none()
                            && detail.geometry.is_none()
                    }
                    AnchorKind::Region => {
                        source.paragraph_id.is_empty()
                            && detail.extractor_version.is_none()
                            && detail.paragraph_hash.is_none()
                            && detail.rect.is_some_and(|rect| rect.validate().is_ok())
                            && detail
                                .geometry
                                .is_some_and(|geometry| geometry.validate().is_ok())
                    }
                    AnchorKind::Page => {
                        source.paragraph_id.is_empty()
                            && detail.rect.is_none()
                            && detail.geometry.is_none()
                            && detail.extractor_version.is_none()
                            && detail.paragraph_hash.is_none()
                    }
                }
        });
    let invalid_detail =
        anchor_detail.is_none() && doc.get_map(ANCHORS).get(&source.ref_id).is_some();
    ReadAnchorDetail {
        detail: anchor_detail,
        invalid: invalid_detail,
    }
}

fn resolve_study_anchor(
    doc: &LoroDoc,
    source: &PdfStudySource,
    page_index: Option<u32>,
    input: PdfAnchorInput,
    ref_id: String,
    now: i64,
) -> SaltResult<MaterialSourceAnchor> {
    let material = &source.view.material;
    let check_page = |page| {
        if page >= source.page_count || page_index.is_some_and(|expected| page != expected) {
            return Err(invalid("Anchor is outside the requested physical PDF page"));
        }
        Ok(())
    };
    let (page_index, paragraph_id, excerpt, detail) = match input {
        PdfAnchorInput::ExistingRef { ref_id } => {
            let anchor = read_anchor(doc, &ref_id)
                .filter(|anchor| {
                    !anchor.invalid_detail
                        && anchor.source_ref.material_id == material.material_id
                        && anchor.source_ref.page_id == material.page_id
                        && anchor.source_ref.source_hash == source.source_hash
                })
                .ok_or_else(|| invalid("Anchor does not belong to the reader source version"))?;
            check_page(anchor.source_ref.page_index)?;
            return Ok(anchor);
        }
        PdfAnchorInput::Paragraph {
            page_index,
            paragraph_id,
            excerpt,
            extractor_version,
            paragraph_hash,
        } => (
            page_index,
            paragraph_id,
            excerpt,
            MaterialAnchorDetail {
                extractor_version: Some(extractor_version),
                paragraph_hash: Some(paragraph_hash),
                ..empty_detail(AnchorKind::Paragraph)
            },
        ),
        PdfAnchorInput::Region {
            page_index,
            rect,
            geometry,
            label,
        } => (
            page_index,
            String::new(),
            label.unwrap_or_default(),
            MaterialAnchorDetail {
                rect: Some(rect),
                geometry: Some(geometry),
                ..empty_detail(AnchorKind::Region)
            },
        ),
        PdfAnchorInput::Page { page_index, label } => (
            page_index,
            String::new(),
            label.unwrap_or_default(),
            empty_detail(AnchorKind::Page),
        ),
    };
    check_page(page_index)?;
    if doc.get_map(REFS).get(&ref_id).is_some() || doc.get_map(ANCHORS).get(&ref_id).is_some() {
        return Err(SaltError::WorkflowConflict(
            "The immutable PDF anchor ID is already in use".into(),
        ));
    }
    let source_ref = MaterialSourceRef {
        ref_id: ref_id.clone(),
        material_id: material.material_id.clone(),
        page_id: material.page_id.clone(),
        source_hash: source.source_hash.clone(),
        page_index,
        paragraph_id,
        excerpt,
        created_at_utc: now,
    };
    write_material_source_ref(doc, &source_ref)?;
    write_json_entry(
        doc,
        ANCHORS,
        &ref_id,
        &StoredAnchor {
            material_id: source_ref.material_id.clone(),
            source_hash: source_ref.source_hash.clone(),
            page_id: source_ref.page_id.clone(),
            page_index,
            detail: detail.clone(),
        },
    )?;
    Ok(MaterialSourceAnchor {
        source_ref,
        anchor_detail: Some(detail),
        invalid_detail: false,
    })
}

fn into_map(value: ValueOrContainer) -> Option<LoroMap> {
    match value {
        ValueOrContainer::Container(Container::Map(map)) => Some(map),
        _ => None,
    }
}

fn child(map: &LoroMap, key: &str) -> Option<LoroMap> {
    into_map(map.get(key)?)
}

fn string(map: &LoroMap, key: &str) -> Option<String> {
    match map.get(key)?.get_deep_value() {
        LoroValue::String(value) => Some(value.to_string()),
        _ => None,
    }
}

fn integer(map: &LoroMap, key: &str) -> Option<i64> {
    match map.get(key)?.get_deep_value() {
        LoroValue::I64(value) => Some(value),
        _ => None,
    }
}

fn deleted(map: &LoroMap) -> bool {
    matches!(
        map.get("deleted"),
        Some(ValueOrContainer::Value(LoroValue::Bool(true)))
    )
}

fn create_annotation(
    doc: &LoroDoc,
    id: &str,
    ref_id: &str,
    kind: PdfAnnotationKind,
    color: u32,
    note: &str,
    now: i64,
) -> SaltResult<()> {
    let root = doc.get_map(ANNOTATIONS);
    if root.get(id).is_some() {
        return Err(SaltError::WorkflowConflict(
            "The PDF annotation ID is already in use".into(),
        ));
    }
    let map = root.ensure_mergeable_map(id).map_err(crdt_error)?;
    let kind = serde_json::to_value(kind).map_err(crdt_error)?;
    map.insert("kind", kind.as_str().expect("annotation kind is a string"))
        .map_err(crdt_error)?;
    map.insert("ref_id", ref_id).map_err(crdt_error)?;
    map.insert("color_argb", i64::from(color))
        .map_err(crdt_error)?;
    map.insert("created_at_utc", now).map_err(crdt_error)?;
    map.insert("updated_at_utc", now).map_err(crdt_error)?;
    // A missing tombstone means live. Never write false: a concurrent creation cannot clear true.
    let text = map.ensure_mergeable_text("note").map_err(crdt_error)?;
    text.insert(0, note).map_err(crdt_error)
}

fn find_annotation(
    doc: &LoroDoc,
    source: &PdfStudySource,
    page_index: u32,
    id: &str,
) -> SaltResult<(LoroMap, PdfAnnotationRecord)> {
    let map = child(&doc.get_map(ANNOTATIONS), id)
        .ok_or_else(|| invalid("PDF annotation is unavailable"))?;
    let record = read_annotation(doc, id, &map, |reference| {
        reference.material_id == source.view.material.material_id
            && reference.page_id == source.view.material.page_id
            && reference.source_hash == source.source_hash
            && reference.page_index == page_index
    })
    .ok_or_else(|| invalid("PDF annotation does not belong to the requested page"))?;
    Ok((map, record))
}

fn read_annotation(
    doc: &LoroDoc,
    id: &str,
    map: &LoroMap,
    matches_source: impl FnOnce(&MaterialSourceRef) -> bool,
) -> Option<PdfAnnotationRecord> {
    let anchor = read_anchor(doc, &string(map, "ref_id")?)?;
    let source = anchor.source_ref;
    if !matches_source(&source) {
        return None;
    }
    Some(PdfAnnotationRecord {
        annotation_id: id.into(),
        ref_id: source.ref_id,
        material_id: source.material_id,
        source_hash: source.source_hash,
        page_index: source.page_index,
        excerpt: source.excerpt,
        paragraph_id: source.paragraph_id,
        kind: serde_json::from_value(serde_json::Value::String(string(map, "kind")?)).ok()?,
        color_argb: u32::try_from(integer(map, "color_argb")?).ok()?,
        note_text: string(map, "note").unwrap_or_default(),
        anchor_detail: anchor.anchor_detail,
        created_at_utc: integer(map, "created_at_utc")?,
        updated_at_utc: integer(map, "updated_at_utc")?,
        deleted: deleted(map),
    })
}

fn ink_page(
    doc: &LoroDoc,
    material_id: &str,
    source_hash: &str,
    page_index: u32,
) -> Option<LoroMap> {
    child(
        &child(&child(&doc.get_map(INK), material_id)?, source_hash)?,
        &page_index.to_string(),
    )
}

fn stroke_codec() -> impl Options {
    bincode::DefaultOptions::new().with_limit(64 * 1024)
}

fn read_stroke(map: &LoroMap) -> Option<DeltaStroke> {
    let LoroValue::Binary(bytes) = map.get("delta_v1")?.get_deep_value() else {
        return None;
    };
    let stroke: DeltaStroke = stroke_codec().deserialize(&bytes).ok()?;
    (!stroke.dx.is_empty()
        && stroke.dx.len() <= MAX_PDF_INK_POINTS
        && stroke.dx.len() == stroke.dy.len()
        && stroke.dx.len() == stroke.pressure_q.len()
        && stroke.dx.len() == stroke.dt_ms.len())
    .then_some(stroke)
}

fn number(map: &LoroMap, key: &str) -> Option<f32> {
    match map.get(key)?.get_deep_value() {
        LoroValue::Double(value) if value.is_finite() => Some(value as f32),
        _ => None,
    }
}

fn stroke_dto(stroke: DeltaStroke, map: &LoroMap) -> Option<PdfInkStrokeDto> {
    let width = number(map, "logical_width")?;
    let height = number(map, "logical_height")?;
    if width <= 0.0 || height <= 0.0 {
        return None;
    }
    let points = stroke
        .decode_points()
        .into_iter()
        .map(|point| PdfInkPoint {
            x: point.x.clamp(0.0, width),
            y: point.y.clamp(0.0, height),
            pressure: point.pressure,
            dt_ms: point.dt_ms as u16,
        })
        .collect();
    Some(PdfInkStrokeDto {
        stroke_id: stroke.stroke_id,
        brush_kind: string(map, "brush_kind")?,
        color_argb: stroke.color_argb,
        base_width: stroke.base_width,
        coord_version: u32::try_from(integer(map, "coord_version")?).ok()?,
        points,
        created_at_utc: stroke.created_at_utc,
    })
}

fn append_ink(
    doc: &LoroDoc,
    source: &PdfStudySource,
    page_index: u32,
    geometry: PageGeometry,
    strokes: Vec<PdfInkStrokeInput>,
    now: i64,
) -> SaltResult<()> {
    let page = doc
        .get_map(INK)
        .ensure_mergeable_map(&source.view.material.material_id)
        .map_err(crdt_error)?
        .ensure_mergeable_map(&source.source_hash)
        .map_err(crdt_error)?
        .ensure_mergeable_map(&page_index.to_string())
        .map_err(crdt_error)?;
    for stroke in strokes {
        let brush = stroke.validate(geometry)?;
        let points: Vec<_> = stroke
            .points
            .iter()
            .map(|point| RawStrokePoint {
                x: point.x,
                y: point.y,
                pressure: point.pressure,
                dt_ms: u32::from(point.dt_ms),
            })
            .collect();
        let mut delta = compress_stroke(
            &points,
            brush,
            stroke.color_argb,
            stroke.base_width,
            Some(stroke.stroke_id.clone()),
        )?;
        if let Some(old) = child(&page, &stroke.stroke_id) {
            let previous = read_stroke(&old).ok_or_else(|| invalid("Invalid stored PDF stroke"))?;
            delta.created_at_utc = previous.created_at_utc;
            if delta != previous
                || integer(&old, "coord_version") != Some(i64::from(stroke.coord_version))
            {
                return Err(SaltError::WorkflowConflict(
                    "PDF stroke ID already has different content".into(),
                ));
            }
            continue;
        }
        delta.created_at_utc = now;
        let bytes = stroke_codec().serialize(&delta).map_err(crdt_error)?;
        let map = page
            .ensure_mergeable_map(&stroke.stroke_id)
            .map_err(crdt_error)?;
        map.insert("delta_v1", LoroValue::Binary(bytes.into()))
            .map_err(crdt_error)?;
        map.insert("coord_version", i64::from(stroke.coord_version))
            .map_err(crdt_error)?;
        map.insert("logical_width", f64::from(geometry.logical_width))
            .map_err(crdt_error)?;
        map.insert("logical_height", f64::from(geometry.logical_height))
            .map_err(crdt_error)?;
        map.insert("brush_kind", stroke.brush_kind)
            .map_err(crdt_error)?;
        map.insert("color_argb", i64::from(stroke.color_argb))
            .map_err(crdt_error)?;
        map.insert("base_width", f64::from(stroke.base_width))
            .map_err(crdt_error)?;
        map.insert("created_at_utc", now).map_err(crdt_error)?;
    }
    Ok(())
}

fn erase_ink(
    doc: &LoroDoc,
    source: &PdfStudySource,
    page_index: u32,
    geometry: PageGeometry,
    request: ErasePdfInkRequest,
    now: i64,
) -> SaltResult<()> {
    let circle = request.validate(geometry)?;
    let Some(page) = ink_page(
        doc,
        &source.view.material.material_id,
        &source.source_hash,
        page_index,
    ) else {
        return Ok(());
    };
    let targets: std::collections::HashSet<_> =
        request.stroke_ids.iter().map(String::as_str).collect();
    let mut matched = Vec::new();
    page.for_each(|id, value| {
        if let Some(map) = into_map(value).filter(|map| !deleted(map)) {
            let hit = targets.contains(id)
                || circle.is_some_and(|circle| {
                    read_stroke(&map).is_some_and(|stroke| stroke_hits_circle(&stroke, circle))
                });
            if hit {
                matched.push(map);
            }
        }
    });
    for map in matched {
        map.insert("deleted", true).map_err(crdt_error)?;
        map.insert("updated_at_utc", now).map_err(crdt_error)?;
    }
    Ok(())
}

fn stroke_hits_circle(stroke: &DeltaStroke, (x, y, radius): (f32, f32, f32)) -> bool {
    let reach = radius + stroke.base_width * 0.5;
    let points = stroke.decode_points();
    let mut previous = &points[0];
    for point in &points {
        let vx = point.x - previous.x;
        let vy = point.y - previous.y;
        let len_squared = vx * vx + vy * vy;
        let t = if len_squared > 0.0 {
            (((x - previous.x) * vx + (y - previous.y) * vy) / len_squared).clamp(0.0, 1.0)
        } else {
            0.0
        };
        let dx = x - (previous.x + t * vx);
        let dy = y - (previous.y + t * vy);
        if dx * dx + dy * dy <= reach * reach {
            return true;
        }
        previous = point;
    }
    false
}

pub(super) fn canonical_study_state(
    doc: &LoroDoc,
) -> SaltResult<BTreeMap<&'static str, serde_json::Value>> {
    let mut state = BTreeMap::new();
    for name in [
        ANCHORS,
        ANNOTATIONS,
        INK,
        RECEIPTS,
        CARD_SOURCE_MATERIALS,
        "card_updated_at",
        crate::recall::RECALL_RECORDS,
        crate::recall::RECALL_INK,
        crate::exam::EXAM_RECORDS,
        crate::exam::EXAM_INK,
        crate::exam::MISTAKE_EVENTS,
        crate::exam::EXAM_RECEIPTS,
        "trash_events",
    ] {
        let LoroValue::Map(values) = doc.get_map(name).get_deep_value() else {
            continue;
        };
        if !values.is_empty() {
            state.insert(name, canonical_study_value(&LoroValue::Map(values))?);
        }
    }
    Ok(state)
}

pub(super) fn canonical_study_value(value: &LoroValue) -> SaltResult<serde_json::Value> {
    use serde_json::Value;
    Ok(match value {
        LoroValue::Map(entries) => {
            let sorted: BTreeMap<_, _> = entries.iter().collect();
            let fields = sorted
                .into_iter()
                .map(|(id, value)| Ok((id.clone(), canonical_study_value(value)?)))
                .collect::<SaltResult<_>>()?;
            Value::Object(fields)
        }
        LoroValue::List(items) => Value::Array(
            items
                .iter()
                .map(canonical_study_value)
                .collect::<SaltResult<_>>()?,
        ),
        // Hash the binary payload without expanding each compressed byte into a JSON value.
        LoroValue::Binary(bytes) => serde_json::json!({ "binary_sha256": sha256_hex(bytes) }),
        value => serde_json::to_value(value).map_err(crdt_error)?,
    })
}

#[cfg(test)]
#[path = "reading_tests.rs"]
mod tests;
