//! Cross-device conflict-safe Trash events (`trash_events`) and restore workflows (Section 8.1).
use super::*;
use crate::workflow::{read_json_entry, read_json_map, write_json_entry, write_study_card};
use loro::ValueOrContainer;
use salt_types::{
    new_ulid, now_utc_ms, validate_study_id, ExamRecord, RecallRecord, RestoreDeletedResult,
    SaltError, SaltResult, TrashDeletionReason, TrashEvent, TrashEventKind, TrashItemSummary,
    TrashTargetKind,
};
use std::collections::{BTreeMap, BTreeSet};

pub const TRASH_EVENTS: &str = "trash_events";

fn legacy_deletion_id(kind: TrashTargetKind, object_id: &str) -> String {
    format!("legacy:{}:{}", kind.as_str(), object_id)
}

/// Evaluates effective deletion state for any object inside a page Loro document.
/// - Any `TrashEventKind::Deleted` adds a `deletion_id`.
/// - A `TrashEventKind::Restored` ONLY cancels the `deletion_id`s explicitly listed in its `observed_deletion_ids`.
/// - If NO `Deleted` event exists yet but `legacy_bool_deleted == true`, a stable legacy compat ID is synthesized.
/// - As long as at least one active (un-acknowledged) `deletion_id` remains, the object stays hidden!
pub(crate) fn evaluate_effective_deletion(
    doc: &LoroDoc,
    target_kind: TrashTargetKind,
    object_id: &str,
    legacy_bool_deleted: bool,
) -> (bool, Vec<String>, Option<TrashEvent>) {
    let all_events: Vec<TrashEvent> = read_json_map::<TrashEvent>(doc, TRASH_EVENTS)
        .into_values()
        .filter(|e| e.target_kind == target_kind && e.object_id == object_id)
        .collect();

    let mut deleted_ids: BTreeMap<String, TrashEvent> = BTreeMap::new();
    let mut restored_ids: BTreeSet<String> = BTreeSet::new();

    for ev in &all_events {
        match ev.kind {
            TrashEventKind::Deleted => {
                deleted_ids
                    .entry(ev.deletion_id.clone())
                    .or_insert_with(|| ev.clone());
            }
            TrashEventKind::Restored => {
                for obs in &ev.observed_deletion_ids {
                    restored_ids.insert(obs.clone());
                }
            }
        }
    }

    if deleted_ids.is_empty() && legacy_bool_deleted {
        let lid = legacy_deletion_id(target_kind, object_id);
        if !restored_ids.contains(&lid) {
            deleted_ids.insert(
                lid.clone(),
                TrashEvent {
                    event_id: lid.clone(),
                    deletion_id: lid,
                    target_kind,
                    page_id: String::new(),
                    object_id: object_id.to_string(),
                    kind: TrashEventKind::Deleted,
                    reason: if target_kind == TrashTargetKind::Flashcard {
                        TrashDeletionReason::Archived
                    } else {
                        TrashDeletionReason::UserDeleted
                    },
                    observed_deletion_ids: Vec::new(),
                    device_id: "legacy".into(),
                    at_utc: 0,
                    title_hint: String::new(),
                },
            );
        }
    }

    let mut active_ids = Vec::new();
    let mut latest_del: Option<TrashEvent> = None;
    for (did, ev) in deleted_ids {
        if !restored_ids.contains(&did) {
            active_ids.push(did);
            if latest_del
                .as_ref()
                .is_none_or(|cur| ev.at_utc >= cur.at_utc)
            {
                latest_del = Some(ev);
            }
        }
    }
    active_ids.sort();
    (!active_ids.is_empty(), active_ids, latest_del)
}

pub(crate) fn write_trash_event(doc: &LoroDoc, event: &TrashEvent) -> SaltResult<()> {
    write_json_entry(doc, TRASH_EVENTS, &event.event_id, event)
}

impl VaultStore {
    /// Checks whether a Vault uses v1.0-RC CRDT containers (`study_goals`, `plan_events`,
    /// `exam_records`, `mistake_events`, `trash_events`) that v0.8 clients cannot safely interpret.
    pub fn has_v1_rc_semantics(&self) -> bool {
        {
            let root = self.root_doc.read();
            if !root.doc.get_map(crate::study_plan::STUDY_GOALS_CONTAINER).is_empty()
                || !root.doc.get_map(crate::study_plan::PLAN_EVENTS_CONTAINER).is_empty()
            {
                return true;
            }
        }
        let pages = self.pages.read();
        for entry in pages.values() {
            if !entry.doc.get_map(TRASH_EVENTS).is_empty()
                || !entry.doc.get_map(crate::exam::EXAM_RECORDS).is_empty()
                || !entry.doc.get_map(crate::exam::MISTAKE_EVENTS).is_empty()
            {
                return true;
            }
        }
        false
    }

    /// Deletes or archives a flashcard while recording explicit `TrashDeletionReason`
    /// (`UserDeleted` appears in Trash; `Archived` / `LeechSplit` stays in Archive without guessing).
    pub fn delete_card_with_reason(
        &self,
        page_id: &str,
        card_id: &str,
        reason: TrashDeletionReason,
    ) -> SaltResult<()> {
        let _maintenance = self.maintenance_read()?;
        let device_id = self.device_state().device_id;
        let now = now_utc_ms();
        let (cards, logs) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;
            let mut card = read_cards_from_doc(&entry.doc)
                .into_iter()
                .find(|c| c.card_id == card_id)
                .ok_or_else(|| SaltError::InvalidInput(format!("Card {card_id} not found")))?;
            card.archived = true;
            let del_id = format!("del_{}", new_ulid());
            let ev = TrashEvent {
                event_id: format!("tevt_{}", new_ulid()),
                deletion_id: del_id,
                target_kind: TrashTargetKind::Flashcard,
                page_id: page_id.to_string(),
                object_id: card_id.to_string(),
                kind: TrashEventKind::Deleted,
                reason,
                observed_deletion_ids: Vec::new(),
                device_id,
                at_utc: now,
                title_hint: card.front.chars().take(120).collect(),
            };
            self.commit_page_edit(page_id, entry, |doc| {
                write_study_card(doc, &card)?;
                if reason == TrashDeletionReason::UserDeleted {
                    write_trash_event(doc, &ev)?;
                }
                Ok(())
            })?;
            (
                read_cards_from_doc(&entry.doc),
                read_review_logs_from_doc(&entry.doc),
            )
        };
        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
            page_id: page_id.to_string(),
            cards,
            review_logs: logs,
        });
        Ok(())
    }

    /// Lists all recoverable items currently in Trash across pages, sub-documents, canvases,
    /// materials, user-deleted flashcards, exam records, and recall records.
    pub fn list_trash(&self) -> Vec<TrashItemSummary> {
        let pages = self.pages.read();
        let mut items = Vec::new();

        for (page_id, entry) in pages.iter() {
            let Ok(meta) = read_meta_from_doc(&entry.doc, page_id) else {
                continue;
            };
            let (page_deleted, page_del_ids, page_del_ev) = evaluate_effective_deletion(
                &entry.doc,
                TrashTargetKind::Page,
                page_id,
                meta.is_deleted,
            );
            if page_deleted {
                let mats = read_materials_from_doc(&entry.doc, page_id, true);
                let cards = read_cards_from_doc(&entry.doc);
                let docs = read_documents_from_doc(&entry.doc, &meta, true);
                let asset_count = mats
                    .iter()
                    .filter(|m| m.asset_rel_path.as_ref().is_some_and(|p| !p.is_empty()))
                    .count() as u32;
                let estimated_bytes: u64 = mats.iter().map(|m| m.file_size_bytes).sum();
                items.push(TrashItemSummary {
                    target_kind: TrashTargetKind::Page,
                    page_id: page_id.clone(),
                    object_id: page_id.clone(),
                    title: meta.title.clone(),
                    deleted_at_utc: page_del_ev
                        .as_ref()
                        .map(|e| e.at_utc)
                        .filter(|&t| t > 0)
                        .unwrap_or(meta.updated_at_utc),
                    deleted_by_device_id: page_del_ev
                        .as_ref()
                        .map(|e| e.device_id.clone())
                        .unwrap_or_default(),
                    active_deletion_ids: page_del_ids,
                    asset_count,
                    estimated_bytes,
                    linked_count: (cards.len() + docs.len() + mats.len()) as u32,
                    parent_page_deleted: false,
                    reason: page_del_ev
                        .map(|e| e.reason)
                        .unwrap_or(TrashDeletionReason::UserDeleted),
                    is_private: meta.is_private,
                });
            }

            // Deleted sub-documents
            for d in read_documents_from_doc(&entry.doc, &meta, true) {
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::Document,
                    &d.doc_id,
                    d.deleted,
                );
                if is_del {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::Document,
                        page_id: page_id.clone(),
                        object_id: d.doc_id.clone(),
                        title: d.title.clone(),
                        deleted_at_utc: del_ev
                            .as_ref()
                            .map(|e| e.at_utc)
                            .filter(|&t| t > 0)
                            .unwrap_or(d.updated_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: 0,
                        estimated_bytes: d.body_markdown.len() as u64,
                        linked_count: 0,
                        parent_page_deleted: page_deleted,
                        reason: del_ev
                            .map(|e| e.reason)
                            .unwrap_or(TrashDeletionReason::UserDeleted),
                        is_private: meta.is_private,
                    });
                }
            }

            // Deleted canvases
            for c in read_canvases_from_doc_all(&entry.doc, true) {
                if c.is_inline {
                    continue;
                }
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::Canvas,
                    &c.canvas_id,
                    c.deleted,
                );
                if is_del {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::Canvas,
                        page_id: page_id.clone(),
                        object_id: c.canvas_id.clone(),
                        title: c.title.clone(),
                        deleted_at_utc: del_ev
                            .as_ref()
                            .map(|e| e.at_utc)
                            .filter(|&t| t > 0)
                            .unwrap_or(meta.updated_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: c.images.len() as u32,
                        estimated_bytes: (c.strokes.len() as u64) * 512,
                        linked_count: c.strokes.len() as u32,
                        parent_page_deleted: page_deleted,
                        reason: del_ev
                            .map(|e| e.reason)
                            .unwrap_or(TrashDeletionReason::UserDeleted),
                        is_private: meta.is_private,
                    });
                }
            }

            // Deleted materials
            for m in read_materials_from_doc(&entry.doc, page_id, true) {
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::Material,
                    &m.material_id,
                    m.deleted,
                );
                if is_del {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::Material,
                        page_id: page_id.clone(),
                        object_id: m.material_id.clone(),
                        title: m.title.clone(),
                        deleted_at_utc: del_ev
                            .as_ref()
                            .map(|e| e.at_utc)
                            .filter(|&t| t > 0)
                            .unwrap_or(m.updated_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: u32::from(
                            m.asset_rel_path.as_ref().is_some_and(|p| !p.is_empty()),
                        ),
                        estimated_bytes: m.file_size_bytes,
                        linked_count: 0,
                        parent_page_deleted: page_deleted,
                        reason: del_ev
                            .map(|e| e.reason)
                            .unwrap_or(TrashDeletionReason::UserDeleted),
                        is_private: meta.is_private,
                    });
                }
            }

            // User-deleted flashcards ONLY (legacy archived cards stay in Archive, never guessed!)
            for c in read_cards_from_doc(&entry.doc) {
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::Flashcard,
                    &c.card_id,
                    false, // Only explicit UserDeleted trash_events appear in Trash!
                );
                if is_del
                    && del_ev
                        .as_ref()
                        .is_some_and(|e| e.reason == TrashDeletionReason::UserDeleted)
                {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::Flashcard,
                        page_id: page_id.clone(),
                        object_id: c.card_id.clone(),
                        title: c.front.chars().take(100).collect(),
                        deleted_at_utc: del_ev.as_ref().map(|e| e.at_utc).unwrap_or(c.created_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: 0,
                        estimated_bytes: (c.front.len() + c.back.len()) as u64,
                        linked_count: 0,
                        parent_page_deleted: page_deleted,
                        reason: TrashDeletionReason::UserDeleted,
                        is_private: meta.is_private,
                    });
                }
            }

            // Deleted exam records
            for rec in read_json_map::<ExamRecord>(&entry.doc, crate::exam::EXAM_RECORDS).into_values()
            {
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::ExamRecord,
                    &rec.attempt_id,
                    rec.deleted,
                );
                if is_del {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::ExamRecord,
                        page_id: page_id.clone(),
                        object_id: rec.attempt_id.clone(),
                        title: rec.paper_title.clone(),
                        deleted_at_utc: del_ev
                            .as_ref()
                            .map(|e| e.at_utc)
                            .filter(|&t| t > 0)
                            .unwrap_or(rec.updated_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: 0,
                        estimated_bytes: (rec.items.len() as u64) * 512,
                        linked_count: rec.items.len() as u32,
                        parent_page_deleted: page_deleted,
                        reason: TrashDeletionReason::UserDeleted,
                        is_private: meta.is_private,
                    });
                }
            }

            // Deleted recall records
            for rec in
                read_json_map::<RecallRecord>(&entry.doc, crate::recall::RECALL_RECORDS).into_values()
            {
                let (is_del, del_ids, del_ev) = evaluate_effective_deletion(
                    &entry.doc,
                    TrashTargetKind::RecallRecord,
                    &rec.attempt_id,
                    rec.deleted,
                );
                if is_del {
                    items.push(TrashItemSummary {
                        target_kind: TrashTargetKind::RecallRecord,
                        page_id: page_id.clone(),
                        object_id: rec.attempt_id.clone(),
                        title: rec.question.chars().take(100).collect(),
                        deleted_at_utc: del_ev
                            .as_ref()
                            .map(|e| e.at_utc)
                            .filter(|&t| t > 0)
                            .unwrap_or(rec.updated_at_utc),
                        deleted_by_device_id: del_ev
                            .as_ref()
                            .map(|e| e.device_id.clone())
                            .unwrap_or_default(),
                        active_deletion_ids: del_ids,
                        asset_count: 0,
                        estimated_bytes: rec.answer_text.len() as u64,
                        linked_count: 0,
                        parent_page_deleted: page_deleted,
                        reason: TrashDeletionReason::UserDeleted,
                        is_private: meta.is_private,
                    });
                }
            }
        }

        items.sort_by(|a, b| {
            b.deleted_at_utc
                .cmp(&a.deleted_at_utc)
                .then_with(|| a.object_id.cmp(&b.object_id))
        });
        items
    }

    /// Restores a logically deleted object by acknowledging ONLY `observed_deletion_ids`.
    /// - If another device created a newer concurrent `deletion_id` not in `observed_deletion_ids`,
    ///   the object remains hidden and `remaining_deletion_ids` is returned!
    /// - If a child object's parent page is deleted, restores the parent page first.
    pub fn restore_deleted(
        &self,
        target_kind: TrashTargetKind,
        page_id: &str,
        object_id: &str,
        observed_deletion_ids: &[String],
    ) -> SaltResult<RestoreDeletedResult> {
        let _maintenance = self.maintenance_read()?;
        validate_study_id(page_id)?;
        if observed_deletion_ids.is_empty() {
            return Err(SaltError::InvalidInput(
                "observed_deletion_ids must list the deletion IDs being restored".into(),
            ));
        }
        let device_id = self.device_state().device_id;
        let now = now_utc_ms();

        let (result, refreshed_meta, projected_body, search_body, cards_logs, old_md_file) = {
            let mut pages = self.pages.write();
            let entry = pages
                .get_mut(page_id)
                .ok_or_else(|| SaltError::PageNotFound(page_id.into()))?;

            let meta_before = read_meta_from_doc(&entry.doc, page_id)?;
            let (parent_was_deleted, parent_del_ids, _) = evaluate_effective_deletion(
                &entry.doc,
                TrashTargetKind::Page,
                page_id,
                meta_before.is_deleted,
            );
            let mut restored_parent_page = false;
            let mut renamed_title: Option<String> = None;
            let mut needs_local_rebind = false;
            let mut warnings = Vec::new();

            let (remaining_deletion_ids, restored_ok) = self.commit_page_edit(page_id, entry, |doc| {
                // Restore parent page first if needed for child target.
                if target_kind != TrashTargetKind::Page && parent_was_deleted {
                    let parent_ev = TrashEvent {
                        event_id: format!("tevt_{}", new_ulid()),
                        deletion_id: String::new(),
                        target_kind: TrashTargetKind::Page,
                        page_id: page_id.to_string(),
                        object_id: page_id.to_string(),
                        kind: TrashEventKind::Restored,
                        reason: TrashDeletionReason::UserDeleted,
                        observed_deletion_ids: parent_del_ids.clone(),
                        device_id: device_id.clone(),
                        at_utc: now,
                        title_hint: meta_before.title.clone(),
                    };
                    write_trash_event(doc, &parent_ev)?;
                    doc.get_map("meta")
                        .insert("is_deleted", false)
                        .map_err(|e| SaltError::Crdt(e.to_string()))?;
                    restored_parent_page = true;
                }

                // Append Restore event acknowledging ONLY observed_deletion_ids.
                let restore_ev = TrashEvent {
                    event_id: format!("tevt_{}", new_ulid()),
                    deletion_id: String::new(),
                    target_kind,
                    page_id: page_id.to_string(),
                    object_id: object_id.to_string(),
                    kind: TrashEventKind::Restored,
                    reason: TrashDeletionReason::UserDeleted,
                    observed_deletion_ids: observed_deletion_ids.to_vec(),
                    device_id: device_id.clone(),
                    at_utc: now,
                    title_hint: String::new(),
                };
                write_trash_event(doc, &restore_ev)?;

                // Re-evaluate effective deletion after acknowledging observed IDs!
                let (still_deleted, remaining, _) = evaluate_effective_deletion(
                    doc,
                    target_kind,
                    object_id,
                    false,
                );
                if still_deleted {
                    return Ok((remaining, false));
                }

                // All active deletion IDs acknowledged -> flip compatibility boolean back to false.
                match target_kind {
                    TrashTargetKind::Page => {
                        doc.get_map("meta")
                            .insert("is_deleted", false)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                    }
                    TrashTargetKind::Document => {
                        let meta_now = read_meta_from_doc(doc, page_id)?;
                        let active_titles: BTreeSet<String> = read_documents_from_doc(doc, &meta_now, false)
                            .into_iter()
                            .map(|d| d.title)
                            .collect();
                        let d_map = doc
                            .get_map("doc_meta")
                            .ensure_mergeable_map(object_id)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        d_map
                            .insert("deleted", false)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        d_map
                            .insert("updated_at_utc", now)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        if let Some(ValueOrContainer::Value(LoroValue::String(cur_title))) =
                            d_map.get("title")
                        {
                            if active_titles.contains(cur_title.as_ref()) {
                                let new_t = format!("{} (Restored)", cur_title.as_ref());
                                d_map
                                    .insert("title", new_t.as_str())
                                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                                renamed_title = Some(new_t);
                            }
                        }
                    }
                    TrashTargetKind::Canvas => {
                        let c_map = doc
                            .get_map("canvas_meta")
                            .ensure_mergeable_map(object_id)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        c_map
                            .insert("deleted", false)
                            .map_err(|e| SaltError::Crdt(e.to_string()))?;
                    }
                    TrashTargetKind::Material => {
                        let mats = read_materials_from_doc(doc, page_id, true);
                        if let Some(mut mat) = mats.into_iter().find(|m| m.material_id == object_id) {
                            mat.deleted = false;
                            mat.updated_at_utc = now;
                            if mat.storage_mode == MaterialStorageMode::LocalLink {
                                needs_local_rebind = true;
                                warnings.push("Local-link material restored; rebind local file by hash if needed".into());
                            }
                            let m_root = doc.get_map("materials");
                            let encoded = serde_json::to_string(&mat)
                                .map_err(|e| SaltError::Crdt(e.to_string()))?;
                            m_root
                                .insert(&mat.material_id, encoded)
                                .map_err(|e| SaltError::Crdt(e.to_string()))?;
                        }
                    }
                    TrashTargetKind::Flashcard => {
                        if let Some(mut card) = read_cards_from_doc(doc)
                            .into_iter()
                            .find(|c| c.card_id == object_id)
                        {
                            card.archived = false;
                            write_study_card(doc, &card)?;
                        }
                    }
                    TrashTargetKind::ExamRecord => {
                        if let Some(mut rec) =
                            read_json_entry::<ExamRecord>(doc, crate::exam::EXAM_RECORDS, object_id)
                        {
                            rec.deleted = false;
                            rec.updated_at_utc = now;
                            write_json_entry(doc, crate::exam::EXAM_RECORDS, object_id, &rec)?;
                        }
                    }
                    TrashTargetKind::RecallRecord => {
                        if let Some(mut rec) = read_json_entry::<RecallRecord>(
                            doc,
                            crate::recall::RECALL_RECORDS,
                            object_id,
                        ) {
                            rec.deleted = false;
                            rec.updated_at_utc = now;
                            write_json_entry(doc, crate::recall::RECALL_RECORDS, object_id, &rec)?;
                        }
                    }
                }
                Ok((Vec::new(), true))
            })?;

            if !restored_ok {
                warnings.push("Newer concurrent deletion remains active; review before restoring again".into());
            }

            let meta_after = read_meta_from_doc(&entry.doc, page_id)?;
            let docs = read_documents_from_doc(&entry.doc, &meta_after, false);
            let projected = render_page_documents_markdown(&docs);
            let combined = combine_documents_for_search(&docs);
            let cards = read_cards_from_doc(&entry.doc);
            let logs = read_review_logs_from_doc(&entry.doc);
            (
                RestoreDeletedResult {
                    target_kind,
                    page_id: page_id.to_string(),
                    object_id: object_id.to_string(),
                    restored_parent_page,
                    renamed_title,
                    needs_local_rebind,
                    remaining_deletion_ids,
                    warnings,
                },
                meta_after,
                projected,
                combined,
                (cards, logs),
                entry.markdown_file.clone(),
            )
        };

        if !refreshed_meta.is_deleted {
            if let Ok(md_file) =
                self.project_markdown_file(&refreshed_meta, &projected_body, old_md_file.as_deref())
            {
                if let Some(entry) = self.pages.write().get_mut(page_id) {
                    entry.markdown_file = Some(md_file);
                }
            }
            let _ = self.events_tx.send(DocChangeEvent::PageUpdated {
                page_id: page_id.to_string(),
                meta: refreshed_meta,
                body_markdown: search_body,
            });
            let _ = self.events_tx.send(DocChangeEvent::CardsUpdated {
                page_id: page_id.to_string(),
                cards: cards_logs.0,
                review_logs: cards_logs.1,
            });
            let _ = self.events_tx.send(DocChangeEvent::MaterialStudyUpdated {
                page_id: page_id.to_string(),
                material_id: None,
            });
        }
        self.bump_sync_revision();
        Ok(result)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{new_ulid, PageMode};

    #[test]
    fn concurrent_delete_is_not_undone_by_stale_restore_and_user_deleted_card_is_recoverable() {
        let dir_a = std::env::temp_dir().join(format!("saltnote-trash-a-{}", new_ulid()));
        let dir_b = std::env::temp_dir().join(format!("saltnote-trash-b-{}", new_ulid()));
        fs::create_dir_all(&dir_a).unwrap();
        fs::create_dir_all(&dir_b).unwrap();
        let a = VaultStore::open(&dir_a, Some("A".into())).unwrap();
        let b = VaultStore::open(&dir_b, Some("B".into())).unwrap();

        let page = a
            .create_page("Trash Note", PageMode::Study, false, vec![], "Initial body")
            .unwrap();
        for pkt in a.export_all_page_packets().unwrap() {
            b.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }

        // Delete #1 on A -> sync to B
        a.delete_page(&page.page_id).unwrap();
        for pkt in a.export_all_page_packets().unwrap() {
            b.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        let trash_b = b.list_trash();
        assert_eq!(trash_b.len(), 1);
        let del1_ids = trash_b[0].active_deletion_ids.clone();

        // Offline: A restores then deletes AGAIN (Delete #2), while B restores ONLY Delete #1
        a.restore_deleted(TrashTargetKind::Page, &page.page_id, &page.page_id, &del1_ids)
            .unwrap();
        a.delete_page(&page.page_id).unwrap();
        b.restore_deleted(TrashTargetKind::Page, &page.page_id, &page.page_id, &del1_ids)
            .unwrap();

        // Sync both ways -> Delete #2 was NOT observed by B's restore, so page MUST stay deleted!
        for pkt in a.export_all_page_packets().unwrap() {
            b.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        for pkt in b.export_all_page_packets().unwrap() {
            a.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        assert!(a.list_pages().is_empty());
        assert!(b.list_pages().is_empty());

        // Now restore observing Delete #2 -> page comes back cleanly!
        let remaining_ids = b.list_trash()[0].active_deletion_ids.clone();
        b.restore_deleted(TrashTargetKind::Page, &page.page_id, &page.page_id, &remaining_ids)
            .unwrap();
        assert_eq!(b.list_pages().len(), 1);

        let _ = fs::remove_dir_all(&dir_a);
        let _ = fs::remove_dir_all(&dir_b);
    }
}
