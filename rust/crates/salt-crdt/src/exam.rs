//! Single-page atomic Loro CRDT storage for confirmed Salt Exam records, per-item ink,
//! mistake events, and idempotent commit receipts (Section 5.2).
use super::*;
use crate::workflow::{
    read_json_entry, read_json_map, write_card_source_refs, write_json_entry, write_study_card,
    write_study_document,
};
use loro::{Container, LoroValue, ValueOrContainer};
use salt_types::{
    compute_exam_commit_hash, compute_exam_score_summary, deterministic_mistake_id,
    new_ulid, now_utc_ms, validate_study_id, ExamAnswer, ExamCommitRequest, ExamGrade, ExamPaper,
    ExamReceipt, ExamRecord, ExamReviewDraft, FlashCard, MistakeEvent, MistakeEventKind,
    MistakeReason, PageDocumentSnapshot, PdfInkStrokeDto, SaltError, SaltResult,
};
use std::collections::{BTreeMap, BTreeSet};

pub const EXAM_RECORDS: &str = "exam_records";
pub const EXAM_INK: &str = "exam_ink";
pub const MISTAKE_EVENTS: &str = "mistake_events";
pub const EXAM_RECEIPTS: &str = "exam_receipts";

pub struct ExamVaultCommitRequest<'a> {
    pub attempt_id: &'a str,
    pub destination_page_id: &'a str,
    pub paper: &'a ExamPaper,
    pub mode: salt_types::ExamMode,
    pub goal_ids: &'a [String],
    pub task_instance_id: Option<&'a str>,
    pub assisted: bool,
    pub elapsed_ms: u64,
    pub answers: &'a [ExamAnswer],
    pub grades: &'a [ExamGrade],
    pub strokes_by_item: &'a BTreeMap<String, Vec<PdfInkStrokeDto>>,
    pub review_draft: &'a ExamReviewDraft,
    pub commit_request: &'a ExamCommitRequest,
    pub local_date: &'a str,
}

fn next_day_ymd(local_date: &str, add_days: i64) -> Option<String> {
    let date = chrono::NaiveDate::parse_from_str(local_date, "%Y-%m-%d").ok()?;
    Some((date + chrono::Duration::days(add_days)).format("%Y-%m-%d").to_string())
}

impl VaultStore {
    pub fn find_exam_receipt(
        &self,
        page_id: &str,
        attempt_id: &str,
    ) -> SaltResult<Option<ExamReceipt>> {
        let pages = self.pages.read();
        let Some(entry) = pages.get(page_id) else {
            return Err(SaltError::PageNotFound(page_id.into()));
        };
        Ok(read_json_entry::<ExamReceipt>(&entry.doc, EXAM_RECEIPTS, attempt_id))
    }

    pub fn find_exam_receipt_anywhere(&self, attempt_id: &str) -> Option<ExamReceipt> {
        let pages = self.pages.read();
        for entry in pages.values() {
            if let Some(r) = read_json_entry::<ExamReceipt>(&entry.doc, EXAM_RECEIPTS, attempt_id) {
                return Some(r);
            }
        }
        None
    }

    pub fn get_exam_record(&self, page_id: &str, attempt_id: &str) -> Option<ExamRecord> {
        let pages = self.pages.read();
        let entry = pages.get(page_id)?;
        let record: ExamRecord = read_json_entry(&entry.doc, EXAM_RECORDS, attempt_id)?;
        (!record.deleted).then_some(record)
    }

    pub fn list_exam_records(&self, page_id: Option<&str>) -> Vec<ExamRecord> {
        let pages = self.pages.read();
        let mut out = Vec::new();
        for (pid, entry) in pages.iter() {
            if page_id.is_some_and(|want| want != pid) {
                continue;
            }
            if read_meta_from_doc(&entry.doc, pid)
                .map(|m| m.is_deleted)
                .unwrap_or(true)
            {
                continue;
            }
            for rec in read_json_map::<ExamRecord>(&entry.doc, EXAM_RECORDS).into_values() {
                if !rec.deleted {
                    out.push(rec);
                }
            }
        }
        out.sort_by(|a, b| {
            b.committed_at_utc
                .cmp(&a.committed_at_utc)
                .then_with(|| a.attempt_id.cmp(&b.attempt_id))
        });
        out
    }

    pub fn load_exam_ink(
        &self,
        page_id: &str,
        attempt_id: &str,
        item_id: &str,
    ) -> SaltResult<Vec<PdfInkStrokeDto>> {
        let pages = self.pages.read();
        let entry = pages
            .get(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let key = format!("{attempt_id}:{item_id}");
        let root = entry.doc.get_map(EXAM_INK);
        let Some(ValueOrContainer::Container(Container::Map(item_map))) = root.get(&key) else {
            return Ok(Vec::new());
        };
        let mut strokes = Vec::new();
        item_map.for_each(|_, val| {
            let ValueOrContainer::Value(LoroValue::String(s)) = val else {
                return;
            };
            if let Ok(stroke) = serde_json::from_str::<PdfInkStrokeDto>(s.as_ref()) {
                strokes.push(stroke);
            }
        });
        strokes.sort_by(|a, b| {
            (a.created_at_utc, &a.stroke_id).cmp(&(b.created_at_utc, &b.stroke_id))
        });
        Ok(strokes)
    }

    /// Commits a reviewed exam atomically into a single destination page WAL transaction.
    /// - Recomputes `ExamScoreSummary` and `commit_hash` inside Rust (never trusts client totals).
    /// - Idempotent by `(attempt_id, commit_hash)`.
    /// - Enforces destination privacy when ANY source evidence or source page is private.
    /// - NEVER writes `ReviewLog`.
    pub fn commit_exam_review(
        &self,
        request: ExamVaultCommitRequest<'_>,
    ) -> SaltResult<(ExamReceipt, ExamRecord)> {
        let _maintenance = self.maintenance_read()?;
        validate_study_id(request.attempt_id)?;
        validate_study_id(request.destination_page_id)?;

        // Validate scores & bounds strictly in Rust.
        let score_summary = compute_exam_score_summary(&request.paper.items, request.grades)?;
        let commit_hash = compute_exam_commit_hash(
            request.attempt_id,
            &request.paper.paper_id,
            request.paper.revision,
            request.destination_page_id,
            request.grades,
            request.commit_request,
            request.review_draft,
        )?;

        // Inspect privacy of all referenced evidence pages before taking write lock.
        let any_private_source = {
            let pages = self.pages.read();
            let mut priv_found = request.paper.evidences.iter().any(|e| e.captured_private);
            if !priv_found {
                for ev in &request.paper.evidences {
                    if let Some(src_entry) = pages.get(&ev.owner_page_id) {
                        if read_meta_from_doc(&src_entry.doc, &ev.owner_page_id)
                            .is_ok_and(|m| m.is_private)
                        {
                            priv_found = true;
                            break;
                        }
                    }
                }
            }
            priv_found
        };

        let now = now_utc_ms();
        let evidence_map: BTreeMap<&str, &salt_types::ExamEvidence> = request
            .paper
            .evidences
            .iter()
            .map(|e| (e.evidence_id.as_str(), e))
            .collect();
        let item_map: BTreeMap<&str, &salt_types::ExamItem> = request
            .paper
            .items
            .iter()
            .map(|i| (i.item_id.as_str(), i))
            .collect();
        let grade_map: BTreeMap<&str, &ExamGrade> = request
            .grades
            .iter()
            .map(|g| (g.item_id.as_str(), g))
            .collect();

        let (receipt, record, emitted_docs, emitted_cards, emitted_meta, old_md_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(request.destination_page_id)
                .ok_or_else(|| SaltError::PageNotFound(request.destination_page_id.into()))?;

            // Idempotent receipt check first!
            if let Some(existing) =
                read_json_entry::<ExamReceipt>(&entry.doc, EXAM_RECEIPTS, request.attempt_id)
            {
                if existing.commit_hash != commit_hash {
                    return Err(SaltError::WorkflowConflict(
                        "This exam attempt was already committed with different content".into(),
                    ));
                }
                let rec = read_json_entry::<ExamRecord>(&entry.doc, EXAM_RECORDS, request.attempt_id)
                    .ok_or_else(|| SaltError::Crdt("Committed exam record missing".into()))?;
                return Ok((existing, rec));
            }

            let meta = read_meta_from_doc(&entry.doc, request.destination_page_id)?;
            if meta.is_deleted {
                return Err(SaltError::PageNotFound(request.destination_page_id.into()));
            }
            if any_private_source && !meta.is_private {
                return Err(SaltError::PrivacyBlocked {
                    endpoint: "vault".into(),
                    reason: "An exam containing private evidence can only be committed to a private page".into(),
                });
            }

            let selected_mistakes: BTreeSet<&str> = request
                .commit_request
                .selected_mistake_item_ids
                .iter()
                .map(String::as_str)
                .collect();
            let selected_card_drafts: BTreeSet<&str> = request
                .commit_request
                .selected_card_draft_ids
                .iter()
                .map(String::as_str)
                .collect();

            // Build MistakeEvents only for confirmed non-voided missed items selected by user.
            let mut mistake_events: Vec<MistakeEvent> = Vec::new();
            let mut mistake_ids: Vec<String> = Vec::new();
            for item_id in &selected_mistakes {
                let Some(item) = item_map.get(item_id) else {
                    continue;
                };
                let Some(grade) = grade_map.get(item_id) else {
                    continue;
                };
                if grade.voided || !grade.accepted {
                    continue;
                }
                let awarded = grade.awarded_points_milli.unwrap_or(0);
                let mistake_id = if let Some(origin) = &item.origin {
                    if origin.source_kind == "mistake" && !origin.source_id.is_empty() {
                        origin.source_id.clone()
                    } else {
                        deterministic_mistake_id(request.attempt_id, item_id)
                    }
                } else {
                    deterministic_mistake_id(request.attempt_id, item_id)
                };
                let is_retry = item
                    .origin
                    .as_ref()
                    .is_some_and(|o| o.source_kind == "mistake");
                let kind = if is_retry {
                    if awarded >= item.max_points_milli {
                        MistakeEventKind::RetryPassed
                    } else if awarded > 0 {
                        MistakeEventKind::RetryPartial
                    } else {
                        MistakeEventKind::RetryFailed
                    }
                } else {
                    MistakeEventKind::Recorded
                };
                let reason = request
                    .review_draft
                    .mistake_reasons
                    .get(*item_id)
                    .copied()
                    .unwrap_or(MistakeReason::ConceptUnclear);
                let custom_reason = request
                    .review_draft
                    .mistake_custom_reasons
                    .get(*item_id)
                    .cloned();
                let material_ids: Vec<String> = item
                    .evidence_ids
                    .iter()
                    .filter_map(|eid| evidence_map.get(eid.as_str()).and_then(|e| e.material_id.clone()))
                    .collect::<BTreeSet<_>>()
                    .into_iter()
                    .collect();
                let next_retry = match kind {
                    MistakeEventKind::Recorded | MistakeEventKind::RetryFailed => {
                        next_day_ymd(request.local_date, 1)
                    }
                    MistakeEventKind::RetryPassed if !request.assisted => {
                        next_day_ymd(request.local_date, 3)
                    }
                    _ => next_day_ymd(request.local_date, 1),
                };
                let ev = MistakeEvent {
                    event_id: format!("mevt_{}_{}", request.attempt_id, item_id),
                    mistake_id: mistake_id.clone(),
                    page_id: request.destination_page_id.to_string(),
                    origin_attempt_id: request.attempt_id.to_string(),
                    item_id: (*item_id).to_string(),
                    retry_attempt_id: is_retry.then(|| request.attempt_id.to_string()),
                    parent_item_id: item.origin.as_ref().and_then(|o| o.parent_item_id.clone()),
                    kind,
                    reason,
                    custom_reason,
                    assisted: request.assisted,
                    local_date: request.local_date.to_string(),
                    next_retry_date: next_retry,
                    awarded_points_milli: awarded,
                    max_points_milli: item.max_points_milli,
                    linked_card_id: request
                        .review_draft
                        .card_drafts
                        .iter()
                        .find(|d| d.item_id == *item_id)
                        .and_then(|d| d.linked_card_id.clone()),
                    goal_ids: request.goal_ids.to_vec(),
                    evidence_ids: item.evidence_ids.clone(),
                    material_ids,
                    prompt_preview: item.prompt.chars().take(160).collect(),
                    at_utc: now,
                };
                mistake_ids.push(mistake_id);
                mistake_events.push(ev);
            }

            // Also record RetryPassed events automatically for mistake-origin items answered with full score!
            for item in &request.paper.items {
                let Some(origin) = &item.origin else {
                    continue;
                };
                if origin.source_kind != "mistake" || origin.source_id.is_empty() {
                    continue;
                }
                if selected_mistakes.contains(item.item_id.as_str()) {
                    continue;
                }
                let Some(grade) = grade_map.get(item.item_id.as_str()) else {
                    continue;
                };
                if grade.voided || !grade.accepted {
                    continue;
                }
                let awarded = grade.awarded_points_milli.unwrap_or(0);
                let kind = if awarded >= item.max_points_milli {
                    MistakeEventKind::RetryPassed
                } else if awarded > 0 {
                    MistakeEventKind::RetryPartial
                } else {
                    MistakeEventKind::RetryFailed
                };
                let material_ids: Vec<String> = item
                    .evidence_ids
                    .iter()
                    .filter_map(|eid| evidence_map.get(eid.as_str()).and_then(|e| e.material_id.clone()))
                    .collect::<BTreeSet<_>>()
                    .into_iter()
                    .collect();
                let ev = MistakeEvent {
                    event_id: format!("mevt_{}_{}", request.attempt_id, item.item_id),
                    mistake_id: origin.source_id.clone(),
                    page_id: request.destination_page_id.to_string(),
                    origin_attempt_id: request.attempt_id.to_string(),
                    item_id: item.item_id.clone(),
                    retry_attempt_id: Some(request.attempt_id.to_string()),
                    parent_item_id: origin.parent_item_id.clone(),
                    kind,
                    reason: MistakeReason::ConceptUnclear,
                    custom_reason: None,
                    assisted: request.assisted,
                    local_date: request.local_date.to_string(),
                    next_retry_date: if kind == MistakeEventKind::RetryPassed && !request.assisted {
                        next_day_ymd(request.local_date, 3)
                    } else {
                        next_day_ymd(request.local_date, 1)
                    },
                    awarded_points_milli: awarded,
                    max_points_milli: item.max_points_milli,
                    linked_card_id: None,
                    goal_ids: request.goal_ids.to_vec(),
                    evidence_ids: item.evidence_ids.clone(),
                    material_ids,
                    prompt_preview: item.prompt.chars().take(160).collect(),
                    at_utc: now,
                };
                mistake_ids.push(origin.source_id.clone());
                mistake_events.push(ev);
            }

            // Build selected remedial FlashCards + source ref IDs
            let mut new_cards: Vec<(FlashCard, Vec<String>)> = Vec::new();
            for draft in &request.review_draft.card_drafts {
                if !selected_card_drafts.contains(draft.draft_id.as_str()) {
                    continue;
                }
                if draft.front.trim().is_empty() || draft.back.trim().is_empty() {
                    continue;
                }
                let card = FlashCard {
                    card_id: format!("card_{}", new_ulid()),
                    page_id: request.destination_page_id.to_string(),
                    anchor_halo_id: None,
                    front: draft.front.trim().to_string(),
                    back: draft.back.trim().to_string(),
                    created_at_utc: now,
                    archived: false,
                    card_kind: "exam_remedial".into(),
                    hint_text: None,
                    misconception_note: Some(format!("From exam {}", request.paper.title)),
                };
                let ref_ids: Vec<String> = item_map
                    .get(draft.item_id.as_str())
                    .map(|it| {
                        it.evidence_ids
                            .iter()
                            .filter_map(|eid| {
                                evidence_map
                                    .get(eid.as_str())
                                    .and_then(|e| e.ref_id.clone())
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                new_cards.push((card, ref_ids));
            }
            let card_ids: Vec<String> = new_cards.iter().map(|(c, _)| c.card_id.clone()).collect();

            // Optional correction sub-document
            let correction_doc = if request.commit_request.create_correction_document {
                let existing_docs = read_documents_from_doc(&entry.doc, &meta, true);
                let max_sort = existing_docs.iter().map(|d| d.sort_order).max().unwrap_or(0);
                let mut body = String::new();
                body.push_str(&format!("# {} — 考试复盘\n\n", request.paper.title));
                if let Some(pct) = score_summary.percentage_x100 {
                    body.push_str(&format!(
                        "- 成绩：{:.1} / {:.1}（{:.1}%）\n",
                        score_summary.confirmed_points_milli as f64 / 1000.0,
                        score_summary.effective_max_points_milli as f64 / 1000.0,
                        pct as f64 / 100.0
                    ));
                }
                if !request.review_draft.correction_notes.trim().is_empty() {
                    body.push_str("\n## 总结笔记\n\n");
                    body.push_str(request.review_draft.correction_notes.trim());
                    body.push('\n');
                }
                for ev in &mistake_events {
                    body.push_str(&format!("\n### 错题：{}\n", ev.prompt_preview));
                    for eid in &ev.evidence_ids {
                        if let Some(src) = evidence_map.get(eid.as_str()) {
                            if let (Some(mid), Some(rid)) = (&src.material_id, &src.ref_id) {
                                let label = src
                                    .page_index
                                    .map(|p| format!("p.{}", p + 1))
                                    .unwrap_or_else(|| "原文".into());
                                body.push_str(&format!(
                                    "- [{label}](salt-material://{mid}?ref={rid})\n"
                                ));
                            }
                        }
                    }
                }
                let title = if request.review_draft.correction_title.trim().is_empty() {
                    format!("{} 复盘", request.paper.title)
                } else {
                    request.review_draft.correction_title.trim().to_string()
                };
                Some(PageDocumentSnapshot {
                    doc_id: format!("examdoc_{}", new_ulid()),
                    title,
                    body_markdown: body,
                    sort_order: max_sort + 1,
                    created_at_utc: now,
                    updated_at_utc: now,
                    deleted: false,
                })
            } else {
                None
            };

            let record_id = format!("exrec_{}", request.attempt_id);
            let record = ExamRecord {
                record_id: record_id.clone(),
                attempt_id: request.attempt_id.to_string(),
                paper_id: request.paper.paper_id.clone(),
                paper_version: request.paper.revision,
                paper_title: request.paper.title.clone(),
                destination_page_id: request.destination_page_id.to_string(),
                mode: request.mode,
                goal_ids: request.goal_ids.to_vec(),
                task_instance_id: request.task_instance_id.map(str::to_string),
                assisted: request.assisted,
                elapsed_ms: request.elapsed_ms,
                score_summary: score_summary.clone(),
                items: request.paper.items.clone(),
                keys: request.paper.keys.clone(),
                evidences: request.paper.evidences.clone(),
                answers: request.answers.to_vec(),
                grades: request.grades.to_vec(),
                committed_at_utc: now,
                updated_at_utc: now,
                deleted: false,
            };
            let receipt = ExamReceipt {
                attempt_id: request.attempt_id.to_string(),
                commit_hash,
                destination_page_id: request.destination_page_id.to_string(),
                record_id,
                task_instance_id: request.task_instance_id.map(str::to_string),
                mistake_ids,
                card_ids,
                correction_doc_id: correction_doc.as_ref().map(|d| d.doc_id.clone()),
                committed_at_utc: now,
            };

            // Atomic single-page WAL transaction!
            self.commit_page_edit(request.destination_page_id, entry, |doc| {
                write_json_entry(doc, EXAM_RECORDS, request.attempt_id, &record)?;
                write_json_entry(doc, EXAM_RECEIPTS, request.attempt_id, &receipt)?;

                // Write per-item ink strokes
                if !request.strokes_by_item.is_empty() {
                    let ink_root = doc.get_map(EXAM_INK);
                    for (item_id, strokes) in request.strokes_by_item {
                        if strokes.is_empty() {
                            continue;
                        }
                        let key = format!("{}:{item_id}", request.attempt_id);
                        let item_map = ink_root
                            .ensure_mergeable_map(&key)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        for stroke in strokes {
                            let encoded = serde_json::to_string(stroke)
                                .map_err(|e| SaltError::Crdt(e.to_string()))?;
                            item_map
                                .insert(&stroke.stroke_id, encoded)
                                .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        }
                    }
                }

                // Write mistake events
                for ev in &mistake_events {
                    write_json_entry(doc, MISTAKE_EVENTS, &ev.event_id, ev)?;
                }

                // Write selected cards + multi-source refs in the SAME transaction
                for (card, ref_ids) in &new_cards {
                    write_study_card(doc, card)?;
                    if !ref_ids.is_empty() {
                        write_card_source_refs(doc, &card.card_id, ref_ids)?;
                    }
                }

                // Write optional correction sub-document
                if let Some(cdoc) = &correction_doc {
                    write_study_document(
                        doc,
                        &meta,
                        &cdoc.doc_id,
                        &cdoc.title,
                        &cdoc.body_markdown,
                        now,
                    )?;
                }
                Ok(())
            })?;

            let updated_meta = read_meta_from_doc(&entry.doc, request.destination_page_id)?;
            let docs = read_documents_from_doc(&entry.doc, &updated_meta, false);
            let all_cards = read_cards_from_doc(&entry.doc);
            let all_logs = read_review_logs_from_doc(&entry.doc);
            (
                receipt,
                record,
                (
                    render_page_documents_markdown(&docs),
                    combine_documents_for_search(&docs),
                ),
                (all_cards, all_logs, !new_cards.is_empty()),
                updated_meta,
                entry.markdown_file.clone(),
            )
        };

        // Update markdown projection if correction doc was added
        if receipt.correction_doc_id.is_some() {
            if let Ok(md_file) =
                self.project_markdown_file(&emitted_meta, &emitted_docs.0, old_md_file.as_deref())
            {
                if let Some(entry) = self.pages.write().get_mut(request.destination_page_id) {
                    entry.markdown_file = Some(md_file);
                }
            }
        }

        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
            page_id: request.destination_page_id.to_string(),
            meta: emitted_meta,
            body_markdown: emitted_docs.1,
        });
        if emitted_cards.2 {
            let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
                page_id: request.destination_page_id.to_string(),
                cards: emitted_cards.0,
                review_logs: emitted_cards.1,
            });
        }
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: request.destination_page_id.to_string(),
            material_id: None,
        });
        Ok((receipt, record))
    }

    pub fn record_mistake_event(&self, mut event: MistakeEvent) -> SaltResult<MistakeEvent> {
        let _maintenance = self.maintenance_read()?;
        if event.event_id.trim().is_empty() {
            event.event_id = format!("mevt_{}", new_ulid());
        }
        validate_study_id(&event.event_id)?;
        validate_study_id(&event.page_id)?;
        if event.at_utc <= 0 {
            event.at_utc = now_utc_ms();
        }

        let stored = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(&event.page_id)
                .ok_or_else(|| SaltError::PageNotFound(event.page_id.clone()))?;
            let existing = read_json_map::<MistakeEvent>(&entry.doc, MISTAKE_EVENTS);
            if let Some(prev) = existing.get(&event.event_id) {
                return Ok(prev.clone());
            }
            if let Some(retry_id) = event.retry_attempt_id.as_deref() {
                if let Some(dup) = existing.values().find(|e| {
                    e.mistake_id == event.mistake_id
                        && e.retry_attempt_id.as_deref() == Some(retry_id)
                }) {
                    return Ok(dup.clone());
                }
            }
            self.commit_page_edit(&event.page_id, entry, |doc| {
                write_json_entry(doc, MISTAKE_EVENTS, &event.event_id, &event)
            })?;
            event
        };
        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: stored.page_id.clone(),
            material_id: None,
        });
        Ok(stored)
    }

    pub fn list_all_mistake_events(&self) -> Vec<(MistakeEvent, bool)> {
        let pages = self.pages.read();
        let mut out = Vec::new();
        for (pid, entry) in pages.iter() {
            let Ok(meta) = read_meta_from_doc(&entry.doc, pid) else {
                continue;
            };
            if meta.is_deleted {
                continue;
            }
            for ev in read_json_map::<MistakeEvent>(&entry.doc, MISTAKE_EVENTS).into_values() {
                out.push((ev, meta.is_private));
            }
        }
        out.sort_by(|a, b| {
            a.0.at_utc
                .cmp(&b.0.at_utc)
                .then_with(|| a.0.event_id.cmp(&b.0.event_id))
        });
        out
    }

    pub fn delete_exam_record(&self, page_id: &str, attempt_id: &str) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let mut pages = self.pages.write();
        let entry = pages
            .get_mut(page_id)
            .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
        let mut rec = read_json_entry::<ExamRecord>(&entry.doc, EXAM_RECORDS, attempt_id)
            .ok_or_else(|| SaltError::InvalidInput(format!("Exam record {attempt_id} not found")))?;
        rec.deleted = true;
        rec.updated_at_utc = now_utc_ms();
        self.commit_page_edit(page_id, entry, |doc| {
            write_json_entry(doc, EXAM_RECORDS, attempt_id, &rec)
        })?;
        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
            page_id: page_id.to_string(),
            material_id: None,
        });
        Ok(())
    }
}
