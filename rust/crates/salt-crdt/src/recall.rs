use super::*;
use crate::reading::RecallProjectionSummary;
use crate::workflow::{
    crdt_error, read_json_entry, read_json_map, write_card_source_refs, write_json_entry,
    write_material_source_ref, write_study_card, write_study_document,
};
use bincode::Options;
use loro::{Container, ValueOrContainer};
use salt_canvas::compress_stroke;
use salt_types::{
    compute_recall_commit_fingerprint, material_citation_markdown, validate_study_id, AnchorKind,
    BrushKind, CanvasSnapshot, FlashCard, MaterialAnchorDetail, MaterialKind, MaterialSourceRef,
    MaterialStorageMode, PdfAnchorInput, PdfErrorCode, PdfInkPoint, PdfInkStrokeDto,
    RawStrokePoint, RecallCommitReceipt, RecallFinding, RecallRecord, RecallReviewDraft,
    RecallScope, StudyCommitReceipt, MAX_PDF_EXCERPT_CHARS,
};

pub const RECALL_RECORDS: &str = "recall_records";
pub const RECALL_INK: &str = "recall_ink";
const ANCHORS: &str = "material_anchor_details";
const RECEIPTS: &str = "study_receipts";

pub struct RecallVaultCommitRequest<'a> {
    pub attempt_id: &'a str,
    pub owner_page_id: &'a str,
    pub material_id: &'a str,
    pub source_hash: &'a str,
    pub source_is_private: bool,
    pub local_binding: Option<&'a str>,
    pub scope: &'a RecallScope,
    pub question: &'a str,
    pub answer_text: &'a str,
    pub answer_hash: &'a str,
    pub assisted: bool,
    pub elapsed_ms: u64,
    pub previous_attempt_id: Option<&'a str>,
    pub review: &'a RecallReviewDraft,
    pub strokes: &'a [PdfInkStrokeDto],
    pub created_at_utc: i64,
}

#[derive(Serialize, Deserialize)]
struct StoredAnchorSidecar {
    material_id: String,
    source_hash: String,
    page_id: String,
    page_index: u32,
    #[serde(flatten)]
    detail: MaterialAnchorDetail,
}

impl VaultStore {
    pub fn find_recall_receipt(
        &self,
        page_id: &str,
        attempt_id: &str,
    ) -> SaltResult<Option<RecallCommitReceipt>> {
        let pages = self.pages.read();
        let Some(entry) = pages.get(page_id) else {
            return Err(SaltError::PageNotFound(page_id.into()));
        };
        if let Some(study) = read_json_entry::<StudyCommitReceipt>(&entry.doc, RECEIPTS, attempt_id)
        {
            if study.recall_attempt_id.as_deref() == Some(attempt_id) {
                return Ok(Some(RecallCommitReceipt {
                    attempt_id: attempt_id.to_owned(),
                    content_fingerprint: study.content_fingerprint,
                    page_id: study.page_id,
                    material_id: study.material_id,
                    source_hash: study.source_hash,
                    doc_id: study.doc_id,
                    card_ids: study.card_ids,
                    source_ref_ids: study.source_ref_ids,
                    committed_at_utc: study.committed_at_utc,
                }));
            }
        }
        Ok(None)
    }

    pub fn get_recall_record(&self, page_id: &str, attempt_id: &str) -> Option<RecallRecord> {
        let pages = self.pages.read();
        let entry = pages.get(page_id)?;
        let record: RecallRecord = read_json_entry(&entry.doc, RECALL_RECORDS, attempt_id)?;
        (!record.deleted).then_some(record)
    }

    pub fn list_recall_records(
        &self,
        material_id: &str,
        source_hash: Option<&str>,
    ) -> Vec<RecallRecord> {
        let pages = self.pages.read();
        let mut records = Vec::new();
        for (page_id, entry) in pages.iter() {
            if read_meta_from_doc(&entry.doc, page_id)
                .map(|m| m.is_deleted)
                .unwrap_or(true)
            {
                continue;
            }
            for record in read_json_map::<RecallRecord>(&entry.doc, RECALL_RECORDS).into_values() {
                if !record.deleted
                    && record.material_id == material_id
                    && source_hash.is_none_or(|h| record.source_hash == h)
                {
                    records.push(record);
                }
            }
        }
        records.sort_by(|a, b| {
            b.updated_at_utc
                .cmp(&a.updated_at_utc)
                .then_with(|| b.attempt_id.cmp(&a.attempt_id))
        });
        records
    }

    pub fn load_recall_ink(
        &self,
        page_id: &str,
        attempt_id: &str,
    ) -> SaltResult<Vec<PdfInkStrokeDto>> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let root = entry.doc.get_map(RECALL_INK);
        let Some(ValueOrContainer::Container(Container::Map(attempt_map))) = root.get(attempt_id)
        else {
            return Ok(Vec::new());
        };
        let mut strokes = Vec::new();
        attempt_map.for_each(|stroke_id, value| {
            let ValueOrContainer::Container(Container::Map(smap)) = value else {
                return;
            };
            if let Some(stroke) = decode_recall_stroke(stroke_id, &smap) {
                strokes.push(stroke);
            }
        });
        strokes.sort_by(|a, b| {
            (a.created_at_utc, &a.stroke_id).cmp(&(b.created_at_utc, &b.stroke_id))
        });
        Ok(strokes)
    }

    pub fn commit_recall_review(
        &self,
        request: RecallVaultCommitRequest<'_>,
    ) -> SaltResult<(RecallCommitReceipt, RecallRecord)> {
        let _maintenance = self.maintenance_read()?;
        validate_study_id(request.attempt_id)?;
        let mut review = request.review.clone();
        review.sanitize_links();
        review.validate()?;

        let fingerprint = compute_recall_commit_fingerprint(
            request.attempt_id,
            request.material_id,
            request.source_hash,
            request.answer_hash,
            &review,
        )?;

        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(request.owner_page_id)
            .ok_or_else(|| SaltError::PageNotFound(request.owner_page_id.into()))?;

        // Idempotent receipt check first!
        if let Some(existing) =
            read_json_entry::<StudyCommitReceipt>(&entry.doc, RECEIPTS, request.attempt_id)
        {
            if existing.content_fingerprint != fingerprint {
                return Err(SaltError::WorkflowConflict(
                    "This recall attempt has already been committed with different content".into(),
                ));
            }
            let receipt = RecallCommitReceipt {
                attempt_id: request.attempt_id.to_owned(),
                content_fingerprint: existing.content_fingerprint,
                page_id: existing.page_id,
                material_id: existing.material_id,
                source_hash: existing.source_hash,
                doc_id: existing.doc_id,
                card_ids: existing.card_ids,
                source_ref_ids: existing.source_ref_ids,
                committed_at_utc: existing.committed_at_utc,
            };
            let record = read_json_entry::<RecallRecord>(&entry.doc, RECALL_RECORDS, request.attempt_id)
                .ok_or_else(|| SaltError::Crdt("Committed recall record missing".into()))?;
            return Ok((receipt, record));
        }

        let meta = read_meta_from_doc(&entry.doc, request.owner_page_id)?;
        if meta.is_deleted {
            return Err(SaltError::PageNotFound(request.owner_page_id.into()));
        }
        if request.source_is_private && !meta.is_private {
            return Err(SaltError::PrivacyBlocked {
                endpoint: "vault".into(),
                reason: "A private recall attempt can only be committed to a private page".into(),
            });
        }
        let material = find_page_material(
            &entry.doc,
            request.owner_page_id,
            request.material_id,
            false,
        )?;
        if material.kind != MaterialKind::Pdf {
            return Err(SaltError::InvalidInput(
                "Recall commit requires a PDF material".into(),
            ));
        }
        let source_changed = match material.storage_mode {
            MaterialStorageMode::VaultAsset => material
                .asset_hash
                .as_deref()
                .is_some_and(|hash| hash != request.source_hash),
            MaterialStorageMode::LocalLink => {
                self.load_material_links()?
                    .get(&material.material_id)
                    .map(|b| b.local_uri_or_path.as_str())
                    != request.local_binding
            }
        };
        if source_changed {
            return Err(
                PdfErrorCode::SourceVersionChanged.error("The PDF source version has changed")
            );
        }

        let now = now_utc_ms();
        let existing_refs = read_json_map::<MaterialSourceRef>(&entry.doc, "material_source_refs");
        let mut new_refs: Vec<(MaterialSourceRef, MaterialAnchorDetail)> = Vec::new();
        let mut ref_ids_used: Vec<String> = Vec::new();
        let mut page_default_ref: BTreeMap<u32, String> = BTreeMap::new();

        // Ensure at least one valid ref per scope page (reusing or creating page-level anchors).
        let scope_pages = request.scope.page_indices();
        for &p in &scope_pages {
            let ref_id = format!("rref_{}", new_ulid());
            let source_ref = MaterialSourceRef {
                ref_id: ref_id.clone(),
                material_id: request.material_id.to_owned(),
                page_id: request.owner_page_id.to_owned(),
                source_hash: request.source_hash.to_owned(),
                page_index: p,
                paragraph_id: String::new(),
                excerpt: format!("p.{}", p + 1),
                created_at_utc: now,
            };
            let detail = MaterialAnchorDetail {
                schema_version: 1,
                kind: AnchorKind::Page,
                extractor_version: None,
                paragraph_hash: None,
                rect: None,
                geometry: None,
            };
            page_default_ref.insert(p, ref_id.clone());
            ref_ids_used.push(ref_id);
            new_refs.push((source_ref, detail));
        }

        let mut resolve_or_create_anchor = |anchor: &PdfAnchorInput| -> String {
            match anchor {
                PdfAnchorInput::ExistingRef { ref_id } => {
                    if let Some(existing) = existing_refs.get(ref_id) {
                        if existing.material_id == request.material_id
                            && existing.source_hash == request.source_hash
                        {
                            if !ref_ids_used.contains(ref_id) {
                                ref_ids_used.push(ref_id.clone());
                            }
                            return ref_id.clone();
                        }
                    }
                    page_default_ref
                        .values()
                        .next()
                        .cloned()
                        .unwrap_or_default()
                }
                PdfAnchorInput::Paragraph {
                    page_index,
                    paragraph_id,
                    excerpt,
                    extractor_version,
                    paragraph_hash,
                } => {
                    let ref_id = format!("rref_{}", new_ulid());
                    let source_ref = MaterialSourceRef {
                        ref_id: ref_id.clone(),
                        material_id: request.material_id.to_owned(),
                        page_id: request.owner_page_id.to_owned(),
                        source_hash: request.source_hash.to_owned(),
                        page_index: *page_index,
                        paragraph_id: paragraph_id.clone(),
                        excerpt: excerpt.chars().take(MAX_PDF_EXCERPT_CHARS).collect(),
                        created_at_utc: now,
                    };
                    let detail = MaterialAnchorDetail {
                        schema_version: 1,
                        kind: AnchorKind::Paragraph,
                        extractor_version: Some(*extractor_version),
                        paragraph_hash: Some(paragraph_hash.clone()),
                        rect: None,
                        geometry: None,
                    };
                    ref_ids_used.push(ref_id.clone());
                    new_refs.push((source_ref, detail));
                    ref_id
                }
                PdfAnchorInput::Region {
                    page_index,
                    rect,
                    geometry,
                    label,
                } => {
                    let ref_id = format!("rref_{}", new_ulid());
                    let source_ref = MaterialSourceRef {
                        ref_id: ref_id.clone(),
                        material_id: request.material_id.to_owned(),
                        page_id: request.owner_page_id.to_owned(),
                        source_hash: request.source_hash.to_owned(),
                        page_index: *page_index,
                        paragraph_id: String::new(),
                        excerpt: label
                            .as_deref()
                            .unwrap_or("")
                            .chars()
                            .take(MAX_PDF_EXCERPT_CHARS)
                            .collect(),
                        created_at_utc: now,
                    };
                    let detail = MaterialAnchorDetail {
                        schema_version: 1,
                        kind: AnchorKind::Region,
                        extractor_version: None,
                        paragraph_hash: None,
                        rect: Some(rect.clone()),
                        geometry: Some(geometry.clone()),
                    };
                    ref_ids_used.push(ref_id.clone());
                    new_refs.push((source_ref, detail));
                    ref_id
                }
                PdfAnchorInput::Page { page_index, label } => {
                    if label.as_deref().unwrap_or("").trim().is_empty() {
                        if let Some(existing) = page_default_ref.get(page_index) {
                            return existing.clone();
                        }
                    }
                    let ref_id = format!("rref_{}", new_ulid());
                    let source_ref = MaterialSourceRef {
                        ref_id: ref_id.clone(),
                        material_id: request.material_id.to_owned(),
                        page_id: request.owner_page_id.to_owned(),
                        source_hash: request.source_hash.to_owned(),
                        page_index: *page_index,
                        paragraph_id: String::new(),
                        excerpt: label
                            .as_deref()
                            .unwrap_or("")
                            .chars()
                            .take(MAX_PDF_EXCERPT_CHARS)
                            .collect(),
                        created_at_utc: now,
                    };
                    let detail = MaterialAnchorDetail {
                        schema_version: 1,
                        kind: AnchorKind::Page,
                        extractor_version: None,
                        paragraph_hash: None,
                        rect: None,
                        geometry: None,
                    };
                    ref_ids_used.push(ref_id.clone());
                    new_refs.push((source_ref, detail));
                    ref_id
                }
            }
        };

        // Keep ONLY accepted findings (unaccepted AI suggestions never enter Vault!).
        let mut accepted_findings: Vec<RecallFinding> = Vec::new();
        let mut cards_to_create: Vec<(FlashCard, Vec<String>)> = Vec::new();

        let mut extra_ref_ids: Vec<String> = Vec::new();
        for mut finding in review.findings.into_iter().filter(|f| f.accepted) {
            let finding_ref_id = if let Some(anchor) = &finding.evidence_anchor {
                Some(resolve_or_create_anchor(anchor))
            } else if let Some(existing_ref_id) = finding.evidence_ref_id.as_deref() {
                if existing_refs.get(existing_ref_id).is_some_and(|r| {
                    r.material_id == request.material_id && r.source_hash == request.source_hash
                }) {
                    extra_ref_ids.push(existing_ref_id.to_owned());
                    Some(existing_ref_id.to_owned())
                } else {
                    finding
                        .evidence_page_index
                        .and_then(|p| page_default_ref.get(&p).cloned())
                }
            } else {
                finding
                    .evidence_page_index
                    .and_then(|p| page_default_ref.get(&p).cloned())
                    .or_else(|| page_default_ref.values().next().cloned())
            };
            finding.evidence_ref_id = finding_ref_id.clone();

            if let Some(card_draft) = finding.card_draft.as_ref().filter(|c| c.selected) {
                let mut card_refs = Vec::new();
                if let Some(anchor) = &card_draft.target_anchor {
                    card_refs.push(resolve_or_create_anchor(anchor));
                }
                for rid in &card_draft.source_ref_ids {
                    if existing_refs.get(rid).is_some_and(|r| {
                        r.material_id == request.material_id && r.source_hash == request.source_hash
                    }) && !card_refs.contains(rid)
                    {
                        card_refs.push(rid.clone());
                    }
                }
                if card_refs.is_empty() {
                    if let Some(fid) = &finding_ref_id {
                        card_refs.push(fid.clone());
                    }
                }
                let card_id = format!("card_{}", new_ulid());
                cards_to_create.push((
                    FlashCard {
                        card_id,
                        page_id: request.owner_page_id.to_owned(),
                        anchor_halo_id: None,
                        front: card_draft.front.trim().to_owned(),
                        back: card_draft.back.trim().to_owned(),
                        created_at_utc: now,
                        archived: false,
                        card_kind: Default::default(),
                        hint_text: None,
                        misconception_note: None,
                    },
                    card_refs,
                ));
            }
            accepted_findings.push(finding);
        }

        // Also include standalone selected cards in review.selected_cards
        for card_draft in review.selected_cards.into_iter().filter(|c| c.selected) {
            let mut card_refs = Vec::new();
            if let Some(anchor) = &card_draft.target_anchor {
                card_refs.push(resolve_or_create_anchor(anchor));
            }
            for rid in &card_draft.source_ref_ids {
                if existing_refs.get(rid).is_some_and(|r| {
                    r.material_id == request.material_id && r.source_hash == request.source_hash
                }) && !card_refs.contains(rid)
                {
                    card_refs.push(rid.clone());
                }
            }
            if card_refs.is_empty() {
                if let Some(first) = page_default_ref.values().next() {
                    card_refs.push(first.clone());
                }
            }
            let card_id = format!("card_{}", new_ulid());
            cards_to_create.push((
                FlashCard {
                    card_id,
                    page_id: request.owner_page_id.to_owned(),
                    anchor_halo_id: None,
                    front: card_draft.front.trim().to_owned(),
                    back: card_draft.back.trim().to_owned(),
                    created_at_utc: now,
                    archived: false,
                    card_kind: Default::default(),
                    hint_text: None,
                    misconception_note: None,
                },
                card_refs,
            ));
        }
        drop(resolve_or_create_anchor);
        for rid in extra_ref_ids {
            if !ref_ids_used.contains(&rid) {
                ref_ids_used.push(rid);
            }
        }

        // Optional correction sub-document
        let doc_output: Option<(String, String, String)> = if review.save_correction_doc {
            let doc_id = format!("doc_{}", new_ulid());
            let mut body = review.correction_doc_body.trim().to_owned();
            let mut citation_links = Vec::new();
            for (&p, rid) in &page_default_ref {
                if let Some((sref, _)) = new_refs.iter().find(|(s, _)| &s.ref_id == rid) {
                    citation_links.push(material_citation_markdown(sref, None));
                } else {
                    let stub = MaterialSourceRef {
                        ref_id: rid.clone(),
                        material_id: request.material_id.to_owned(),
                        page_id: request.owner_page_id.to_owned(),
                        source_hash: request.source_hash.to_owned(),
                        page_index: p,
                        paragraph_id: String::new(),
                        excerpt: String::new(),
                        created_at_utc: now,
                    };
                    citation_links.push(material_citation_markdown(&stub, None));
                }
            }
            if !citation_links.is_empty() {
                body.push_str("\n\n");
                body.push_str(&citation_links.join(" "));
            }
            Some((doc_id, review.correction_doc_title.trim().to_owned(), body))
        } else {
            None
        };

        // Pre-compress recall ink strokes with DeltaStroke
        let mut encoded_strokes: Vec<(&PdfInkStrokeDto, Vec<u8>)> =
            Vec::with_capacity(request.strokes.len());
        for stroke in request.strokes {
            if stroke.points.is_empty() {
                continue;
            }
            let raw: Vec<RawStrokePoint> = stroke
                .points
                .iter()
                .map(|p| RawStrokePoint {
                    x: p.x,
                    y: p.y,
                    pressure: p.pressure,
                    dt_ms: u32::from(p.dt_ms),
                })
                .collect();
            let brush = parse_recall_brush(&stroke.brush_kind);
            let delta = compress_stroke(
                &raw,
                brush,
                stroke.color_argb,
                stroke.base_width,
                Some(stroke.stroke_id.clone()),
            )?;
            let bytes = bincode::DefaultOptions::new()
                .with_limit(256 * 1024)
                .serialize(&delta)
                .map_err(|e| SaltError::Crdt(e.to_string()))?;
            encoded_strokes.push((stroke, bytes));
        }

        let card_ids: Vec<String> = cards_to_create
            .iter()
            .map(|(c, _)| c.card_id.clone())
            .collect();
        let doc_id = doc_output.as_ref().map(|(id, _, _)| id.clone());

        let record = RecallRecord {
            attempt_id: request.attempt_id.to_owned(),
            owner_page_id: request.owner_page_id.to_owned(),
            material_id: request.material_id.to_owned(),
            source_hash: request.source_hash.to_owned(),
            scope: request.scope.clone(),
            question: request.question.to_owned(),
            answer_text: request.answer_text.to_owned(),
            answer_hash: request.answer_hash.to_owned(),
            assisted: request.assisted,
            elapsed_ms: request.elapsed_ms,
            previous_attempt_id: request.previous_attempt_id.map(str::to_owned),
            accepted_findings,
            doc_id: doc_id.clone(),
            card_ids: card_ids.clone(),
            source_ref_ids: ref_ids_used.clone(),
            stroke_count: encoded_strokes.len() as u32,
            created_at_utc: request.created_at_utc,
            updated_at_utc: now,
            deleted: false,
        };

        let study_receipt = StudyCommitReceipt {
            operation_id: request.attempt_id.to_owned(),
            content_fingerprint: fingerprint.clone(),
            page_id: request.owner_page_id.to_owned(),
            material_id: request.material_id.to_owned(),
            source_hash: request.source_hash.to_owned(),
            doc_id: doc_id.clone(),
            card_ids: card_ids.clone(),
            source_ref_ids: ref_ids_used.clone(),
            annotation_ids: Vec::new(),
            recall_attempt_id: Some(request.attempt_id.to_owned()),
            committed_at_utc: now,
        };

        let recall_receipt = RecallCommitReceipt {
            attempt_id: request.attempt_id.to_owned(),
            content_fingerprint: fingerprint,
            page_id: request.owner_page_id.to_owned(),
            material_id: request.material_id.to_owned(),
            source_hash: request.source_hash.to_owned(),
            doc_id: doc_id.clone(),
            card_ids: card_ids.clone(),
            source_ref_ids: ref_ids_used,
            committed_at_utc: now,
        };

        // Single atomic WAL commit!
        self.commit_page_edit(request.owner_page_id, entry, |doc| {
            for (sref, detail) in &new_refs {
                write_material_source_ref(doc, sref)?;
                let sidecar = StoredAnchorSidecar {
                    material_id: sref.material_id.clone(),
                    source_hash: sref.source_hash.clone(),
                    page_id: sref.page_id.clone(),
                    page_index: sref.page_index,
                    detail: detail.clone(),
                };
                write_json_entry(doc, ANCHORS, &sref.ref_id, &sidecar)?;
            }
            if let Some((ref id, ref title, ref body)) = doc_output {
                write_study_document(doc, &meta, id, title, body, now)?;
            }
            for (card, c_refs) in &cards_to_create {
                write_study_card(doc, card)?;
                if !c_refs.is_empty() {
                    write_card_source_refs(doc, &card.card_id, c_refs)?;
                }
            }
            write_json_entry(doc, RECALL_RECORDS, request.attempt_id, &record)?;
            if !encoded_strokes.is_empty() {
                let ink_root = doc.get_map(RECALL_INK);
                let attempt_map = ink_root
                    .ensure_mergeable_map(request.attempt_id)
                    .map_err(crdt_error)?;
                for (stroke, bytes) in &encoded_strokes {
                    let smap = attempt_map
                        .ensure_mergeable_map(&stroke.stroke_id)
                        .map_err(crdt_error)?;
                    smap.insert("delta_v1", bytes.as_slice())
                        .map_err(crdt_error)?;
                    smap.insert("coord_version", i64::from(stroke.coord_version))
                        .map_err(crdt_error)?;
                    smap.insert("brush_kind", stroke.brush_kind.as_str())
                        .map_err(crdt_error)?;
                    smap.insert("color_argb", i64::from(stroke.color_argb))
                        .map_err(crdt_error)?;
                    smap.insert("base_width", f64::from(stroke.base_width))
                        .map_err(crdt_error)?;
                    smap.insert("created_at_utc", stroke.created_at_utc)
                        .map_err(crdt_error)?;
                }
            }
            write_json_entry(doc, RECEIPTS, request.attempt_id, &study_receipt)?;
            doc.get_map("meta")
                .insert("updated_at_utc", now)
                .map_err(crdt_error)?;
            Ok(())
        })?;

        if doc_id.is_some() {
            let mut updated_meta = meta;
            updated_meta.updated_at_utc =
                read_meta_from_doc(&entry.doc, request.owner_page_id)?.updated_at_utc;
            let documents = read_documents_from_doc(&entry.doc, &updated_meta, false);
            let projected = render_page_documents_markdown(&documents);
            if let Ok(file) =
                self.project_markdown_file(&updated_meta, &projected, entry.markdown_file.as_deref())
            {
                entry.markdown_file = Some(file);
            }
            let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
                page_id: request.owner_page_id.to_owned(),
                meta: updated_meta,
                body_markdown: combine_documents_for_search(&documents),
            });
        }
        if !card_ids.is_empty() {
            let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
                page_id: request.owner_page_id.to_owned(),
                cards: read_cards_from_doc(&entry.doc),
                review_logs: read_review_logs_from_doc(&entry.doc),
            });
        }
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: request.owner_page_id.to_owned(),
            material_id: Some(request.material_id.to_owned()),
        });
        drop(pages);

        Ok((recall_receipt, record))
    }

    pub fn delete_recall_record(&self, page_id: &str, attempt_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let Some(mut record) = read_json_entry::<RecallRecord>(&entry.doc, RECALL_RECORDS, attempt_id)
        else {
            return Ok(());
        };
        if record.deleted {
            return Ok(());
        }
        let material_id = record.material_id.clone();
        let now = now_utc_ms();
        record.deleted = true;
        record.updated_at_utc = now;
        self.commit_page_edit(page_id, entry, |doc| {
            write_json_entry(doc, RECALL_RECORDS, attempt_id, &record)?;
            doc.get_map("meta")
                .insert("updated_at_utc", now)
                .map_err(crdt_error)?;
            Ok(())
        })?;
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: page_id.to_owned(),
            material_id: Some(material_id),
        });
        Ok(())
    }

    /// Copies committed recall ink into a brand-new standalone editable note canvas without mutating the original recall.
    pub fn copy_recall_ink_to_canvas(
        &self,
        page_id: &str,
        attempt_id: &str,
        title: Option<String>,
    ) -> SaltResult<CanvasSnapshot> {
        let _maintenance = self.maintenance_read()?;
        let strokes = self.load_recall_ink(page_id, attempt_id)?;
        let record = self
            .get_recall_record(page_id, attempt_id)
            .ok_or_else(|| SaltError::InvalidInput("Recall record not found".into()))?;
        let canvas_title = title
            .map(|t| t.trim().to_owned())
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| {
                if record.question.trim().is_empty() {
                    "Recall Copy".into()
                } else {
                    record.question.chars().take(60).collect()
                }
            });
        let created = self.create_page_canvas(page_id, Some(canvas_title))?;
        for stroke in strokes {
            if stroke.points.is_empty() {
                continue;
            }
            let raw: Vec<RawStrokePoint> = stroke
                .points
                .iter()
                .map(|p| RawStrokePoint {
                    x: p.x,
                    y: p.y,
                    pressure: p.pressure,
                    dt_ms: u32::from(p.dt_ms),
                })
                .collect();
            let brush = parse_recall_brush(&stroke.brush_kind);
            let delta = compress_stroke(
                &raw,
                brush,
                stroke.color_argb,
                stroke.base_width,
                Some(format!("copy_{}", new_ulid())),
            )?;
            self.add_stroke(page_id, &created.canvas_id, &delta)?;
        }
        let snap = self.get_page_snapshot(page_id)?;
        snap.canvases
            .into_iter()
            .find(|c| c.canvas_id == created.canvas_id)
            .ok_or_else(|| SaltError::Crdt("Copied canvas not found".into()))
    }
}

fn parse_recall_brush(kind: &str) -> BrushKind {
    match kind {
        "highlighter" => BrushKind::Highlighter,
        "eraser" => BrushKind::Eraser,
        _ => BrushKind::Pen,
    }
}

fn brush_to_str(brush: BrushKind) -> String {
    match brush {
        BrushKind::Pen => "pen".into(),
        BrushKind::Highlighter => "highlighter".into(),
        BrushKind::Eraser => "eraser".into(),
        BrushKind::HaloAmber => "halo_amber".into(),
        BrushKind::HaloGlacier => "halo_glacier".into(),
        BrushKind::HaloMineral => "halo_mineral".into(),
        BrushKind::HaloEmerald => "halo_emerald".into(),
    }
}

fn decode_recall_stroke(stroke_id: &str, map: &LoroMap) -> Option<PdfInkStrokeDto> {
    let bytes = match map.get("delta_v1")?.get_deep_value() {
        LoroValue::Binary(b) => b,
        _ => return None,
    };
    let delta: DeltaStroke = bincode::DefaultOptions::new()
        .with_limit(256 * 1024)
        .deserialize(&bytes)
        .ok()?;
    let points: Vec<PdfInkPoint> = delta
        .decode_points()
        .into_iter()
        .map(|p| PdfInkPoint {
            x: p.x,
            y: p.y,
            pressure: p.pressure,
            dt_ms: p.dt_ms.min(u32::from(u16::MAX)) as u16,
        })
        .collect();
    let coord_version = match map.get("coord_version").map(|v| v.get_deep_value()) {
        Some(LoroValue::I64(v)) => v as u32,
        _ => 1,
    };
    let created_at_utc = match map.get("created_at_utc").map(|v| v.get_deep_value()) {
        Some(LoroValue::I64(v)) => v,
        _ => 0,
    };
    let brush_kind = match map.get("brush_kind").map(|v| v.get_deep_value()) {
        Some(LoroValue::String(s)) => s.to_string(),
        _ => brush_to_str(delta.brush),
    };
    Some(PdfInkStrokeDto {
        stroke_id: stroke_id.to_owned(),
        brush_kind,
        color_argb: delta.color_argb,
        base_width: delta.base_width,
        coord_version,
        points,
        created_at_utc,
    })
}

pub(super) fn project_recalls(doc: &LoroDoc) -> Vec<RecallProjectionSummary> {
    read_json_map::<RecallRecord>(doc, RECALL_RECORDS)
        .into_values()
        .filter(|r| !r.deleted)
        .map(|r| {
            let page_indices = r.scope.page_indices();
            let title = if r.question.trim().is_empty() {
                "Blank Recall".into()
            } else {
                r.question.clone()
            };
            let summary = r
                .accepted_findings
                .first()
                .map(|f| {
                    if !f.correction.trim().is_empty() {
                        f.correction.clone()
                    } else {
                        f.explanation.clone()
                    }
                })
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| r.answer_text.chars().take(120).collect());
            let adopted_missing_count = r
                .accepted_findings
                .iter()
                .filter(|f| {
                    matches!(
                        f.kind,
                        salt_types::RecallFindingKind::Missing
                            | salt_types::RecallFindingKind::Incorrect
                            | salt_types::RecallFindingKind::Partial
                    )
                })
                .count() as u32;
            let created_card_count = r.card_ids.len() as u32;
            RecallProjectionSummary {
                recall_id: r.attempt_id,
                material_id: r.material_id,
                source_hash: r.source_hash,
                page_indices,
                title,
                summary,
                assisted: r.assisted,
                adopted_missing_count,
                created_card_count,
                updated_at_utc: r.updated_at_utc,
            }
        })
        .collect()
}
