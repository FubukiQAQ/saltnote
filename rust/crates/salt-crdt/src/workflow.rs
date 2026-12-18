use super::*;
use salt_types::{
    validate_text, MaterialSourceRef, PdfErrorCode, PdfPageText, StudyDraftBundle,
    WorkflowCommitReceipt,
};

pub struct MaterialWorkflowCommitRequest<'a> {
    pub run_id: &'a str,
    pub material_id: &'a str,
    pub source_hash: &'a str,
    pub source_is_private: bool,
    pub local_binding: Option<&'a str>,
    pub draft: &'a StudyDraftBundle,
    pub pages: &'a [PdfPageText],
}

impl VaultStore {
    pub fn commit_material_workflow(
        &self,
        page_id: &str,
        request: MaterialWorkflowCommitRequest<'_>,
    ) -> SaltResult<WorkflowCommitReceipt> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        if let Some(receipt) = read_json_entry(&entry.doc, "workflow_receipts", request.run_id) {
            return Ok(receipt);
        }
        let mut meta = read_meta_from_doc(&entry.doc, page_id)?;
        if meta.is_deleted {
            return Err(SaltError::PageNotFound(page_id.into()));
        }
        let material = find_page_material(&entry.doc, page_id, request.material_id, false)?;
        if request.source_is_private && !meta.is_private {
            return Err(SaltError::PrivacyBlocked {
                endpoint: "vault".into(),
                reason: "A private PDF workflow can only be committed to a private page".into(),
            });
        }
        if material.kind != MaterialKind::Pdf {
            return Err(SaltError::InvalidInput(
                "Workflow requires a PDF material".into(),
            ));
        }
        let changed = match material.storage_mode {
            MaterialStorageMode::VaultAsset => material
                .asset_hash
                .as_deref()
                .is_some_and(|hash| hash != request.source_hash),
            MaterialStorageMode::LocalLink => {
                self.load_material_links()?
                    .get(&material.material_id)
                    .map(|binding| binding.local_uri_or_path.as_str())
                    != request.local_binding
            }
        };
        if changed {
            return Err(PdfErrorCode::SourceVersionChanged.error("The PDF source has changed"));
        }

        let paragraph_index: HashMap<_, _> = request
            .pages
            .iter()
            .flat_map(|page| {
                page.paragraphs.iter().map(move |paragraph| {
                    (
                        paragraph.paragraph_id.as_str(),
                        (page.page_index, paragraph),
                    )
                })
            })
            .collect();
        let now = now_utc_ms();
        let mut refs = BTreeMap::new();
        let mut cite = |ids: &[String]| -> SaltResult<Vec<MaterialSourceRef>> {
            if ids.is_empty() || ids.len() > 30 {
                return Err(SaltError::InvalidStudyDraft(
                    "Invalid number of source citations".into(),
                ));
            }
            ids.iter()
                .map(|id| {
                    let (page_index, paragraph) =
                        paragraph_index.get(id.as_str()).ok_or_else(|| {
                            SaltError::InvalidStudyDraft(
                                "Citation is outside the selected PDF paragraphs".into(),
                            )
                        })?;
                    Ok(refs
                        .entry(id.clone())
                        .or_insert_with(|| MaterialSourceRef {
                            ref_id: new_ulid(),
                            material_id: material.material_id.clone(),
                            page_id: page_id.into(),
                            source_hash: request.source_hash.into(),
                            page_index: *page_index,
                            paragraph_id: id.clone(),
                            excerpt: paragraph.text.chars().take(360).collect(),
                            created_at_utc: now,
                        })
                        .clone())
                })
                .collect()
        };

        let mut draft = request.draft.clone();
        draft.sanitize_material_links();
        let mut note_output = None;
        if let Some(note) = draft.note.filter(|note| note.selected) {
            validate_text(&note.title, "Note title", 160, true)?;
            let mut body = String::new();
            for section in note.sections.into_iter().filter(|section| section.selected) {
                validate_text(&section.heading, "Section heading", 160, true)?;
                validate_text(&section.body_markdown, "Section body", 12_000, false)?;
                body.push_str(&format!(
                    "## {}\n\n{}\n\n",
                    section.heading.trim(),
                    section.body_markdown.trim()
                ));
                for source in cite(&section.source_paragraph_ids)? {
                    body.push_str(&format!(
                        "[p.{}](salt-material://{}?ref={}) ",
                        u64::from(source.page_index) + 1,
                        material.material_id,
                        source.ref_id
                    ));
                }
                body.truncate(body.trim_end().len());
                body.push_str("\n\n");
            }
            if !body.is_empty() {
                note_output = Some((
                    format!("doc_{}", new_ulid()),
                    note.title,
                    body.trim_end().to_owned(),
                ));
            }
        }
        let mut cards = Vec::new();
        let mut card_refs = BTreeMap::new();
        for card in draft.cards.into_iter().filter(|card| card.selected) {
            validate_text(&card.front, "Card front", 2_000, false)?;
            validate_text(&card.back, "Card back", 4_000, false)?;
            let card_id = new_ulid();
            card_refs.insert(
                card_id.clone(),
                cite(&card.source_paragraph_ids)?
                    .into_iter()
                    .map(|source| source.ref_id)
                    .collect::<Vec<_>>(),
            );
            cards.push(FlashCard {
                card_id,
                page_id: page_id.into(),
                anchor_halo_id: None,
                front: card.front,
                back: card.back,
                created_at_utc: now,
                archived: false,
                card_kind: String::new(),
                hint_text: None,
                misconception_note: None,
            });
        }
        if note_output.is_none() && cards.is_empty() {
            return Err(SaltError::InvalidInput(
                "Select at least one note section or card to commit".into(),
            ));
        }
        let receipt = WorkflowCommitReceipt {
            run_id: request.run_id.into(),
            page_id: page_id.into(),
            material_id: material.material_id,
            doc_id: note_output.as_ref().map(|(id, ..)| id.clone()),
            card_ids: cards.iter().map(|card| card.card_id.clone()).collect(),
            source_ref_ids: refs.values().map(|source| source.ref_id.clone()).collect(),
            committed_at_utc: now,
        };

        self.commit_page_edit(page_id, entry, |doc| {
            if let Some((doc_id, title, body)) = &note_output {
                write_study_document(doc, &meta, doc_id, title, body, now)?;
            }
            for card in &cards {
                write_study_card(doc, card)?;
            }
            for source in refs.values() {
                write_material_source_ref(doc, source)?;
            }
            for (card_id, ids) in &card_refs {
                write_card_source_refs(doc, card_id, ids)?;
            }
            write_json_entry(doc, "workflow_receipts", request.run_id, &receipt)
        })?;

        meta.updated_at_utc = read_meta_from_doc(&entry.doc, page_id)?.updated_at_utc;
        let documents = read_documents_from_doc(&entry.doc, &meta, false);
        let projected = render_page_documents_markdown(&documents);
        // The WAL and receipt are authoritative. Vault replay can rebuild a failed projection.
        if let Ok(file) =
            self.project_markdown_file(&meta, &projected, entry.markdown_file.as_deref())
        {
            entry.markdown_file = Some(file);
        }
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: page_id.into(),
            meta,
            body_markdown: combine_documents_for_search(&documents),
        });
        let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
            page_id: page_id.into(),
            cards: read_cards_from_doc(&entry.doc),
            review_logs: read_review_logs_from_doc(&entry.doc),
        });
        Ok(receipt)
    }

    pub fn find_workflow_commit_receipt(&self, run_id: &str) -> Option<WorkflowCommitReceipt> {
        self.pages
            .read()
            .values()
            .find_map(|entry| read_json_entry(&entry.doc, "workflow_receipts", run_id))
    }

    pub fn resolve_material_source_ref(
        &self,
        material_id: &str,
        ref_id: &str,
    ) -> SaltResult<Option<MaterialSourceRef>> {
        for entry in self.pages.read().values() {
            if let Some(source) =
                read_json_entry::<MaterialSourceRef>(&entry.doc, "material_source_refs", ref_id)
            {
                if source.material_id == material_id {
                    return Ok(Some(source));
                }
            }
        }
        Ok(None)
    }
}

pub(super) fn crdt_error(error: impl std::fmt::Display) -> SaltError {
    SaltError::Crdt(error.to_string())
}

pub(super) fn write_json_entry(
    doc: &LoroDoc,
    map: &str,
    key: &str,
    value: &impl Serialize,
) -> SaltResult<()> {
    let json = serde_json::to_string(value).map_err(crdt_error)?;
    doc.get_map(map).insert(key, json).map_err(crdt_error)
}

pub(super) fn read_json_entry<T: serde::de::DeserializeOwned>(
    doc: &LoroDoc,
    map: &str,
    key: &str,
) -> Option<T> {
    let LoroValue::String(json) = doc.get_map(map).get(key)?.get_deep_value() else {
        return None;
    };
    serde_json::from_str(&json).ok()
}

pub(super) fn read_json_map<T: serde::de::DeserializeOwned>(
    doc: &LoroDoc,
    map: &str,
) -> BTreeMap<String, T> {
    let LoroValue::Map(values) = doc.get_map(map).get_deep_value() else {
        return BTreeMap::new();
    };
    values
        .iter()
        .filter_map(|(key, value)| {
            let LoroValue::String(json) = value else {
                return None;
            };
            Some((key.clone(), serde_json::from_str(json).ok()?))
        })
        .collect()
}
pub(super) fn write_study_document(
    doc: &LoroDoc,
    meta: &PageMeta,
    doc_id: &str,
    title: &str,
    body: &str,
    now: i64,
) -> SaltResult<()> {
    let sort_order = read_documents_from_doc(doc, meta, true)
        .iter()
        .map(|document| document.sort_order)
        .max()
        .unwrap_or(0)
        .saturating_add(1);
    let map = doc
        .get_map("doc_meta")
        .ensure_mergeable_map(doc_id)
        .map_err(crdt_error)?;
    map.insert("title", title.trim()).map_err(crdt_error)?;
    map.insert("sort_order", sort_order).map_err(crdt_error)?;
    map.insert("created_at_utc", now).map_err(crdt_error)?;
    map.insert("updated_at_utc", now).map_err(crdt_error)?;
    map.insert("deleted", false).map_err(crdt_error)?;
    doc.get_text(doc_text_container_name(doc_id))
        .insert(0, body)
        .map_err(crdt_error)
}

pub(super) fn write_study_card(doc: &LoroDoc, card: &FlashCard) -> SaltResult<()> {
    write_json_entry(doc, "cards", &card.card_id, card)?;
    touch_card_updated_at(doc, &card.card_id)
}

pub(super) fn touch_card_updated_at(doc: &LoroDoc, card_id: &str) -> SaltResult<()> {
    doc.get_map("card_updated_at")
        .insert(card_id, now_utc_ms())
        .map_err(crdt_error)
}

pub(super) fn write_material_source_ref(
    doc: &LoroDoc,
    source: &MaterialSourceRef,
) -> SaltResult<()> {
    write_json_entry(doc, "material_source_refs", &source.ref_id, source)
}

pub(super) fn write_card_source_refs(
    doc: &LoroDoc,
    card_id: &str,
    ref_ids: &[String],
) -> SaltResult<()> {
    write_json_entry(doc, "card_source_refs", card_id, &ref_ids)
}
