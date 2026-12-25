//! Mistake progression projection, exam/mistake backlinks, Atlas metrics, and planner feeding (Section 5).
use crate::planner::{PlannerMistakeCandidate, DEFAULT_MISTAKE_SECONDS};
use crate::IntelEngine;
use salt_crdt::VaultStore;
use salt_types::{
    BacklinkObjectKind, BacklinkOccurrence, ListMaterialBacklinksRequest, MaterialBacklinkItem,
    MistakeEvent, MistakeEventKind, MistakeFilter, MistakeStage, MistakeSummary,
    PlannedTaskSource,
};
use std::collections::{BTreeMap, BTreeSet, HashSet};

/// Pure deterministic projection of `MistakeSummary` from raw `MistakeEvent`s (Section 5.1).
pub fn project_mistakes(events: &[(MistakeEvent, bool)]) -> Vec<MistakeSummary> {
    let mut grouped: BTreeMap<String, Vec<(&MistakeEvent, bool)>> = BTreeMap::new();
    for (ev, is_priv) in events {
        grouped
            .entry(ev.mistake_id.clone())
            .or_default()
            .push((ev, *is_priv));
    }

    let mut summaries = Vec::with_capacity(grouped.len());
    for (mistake_id, mut list) in grouped {
        list.sort_by(|a, b| {
            a.0.at_utc
                .cmp(&b.0.at_utc)
                .then_with(|| a.0.event_id.cmp(&b.0.event_id))
        });

        let first = list[0].0;
        let mut stage = MistakeStage::PendingRetry;
        let mut reason = first.reason;
        let mut custom_reason = first.custom_reason.clone();
        let mut consecutive_independent_passes: u32 = 0;
        let mut last_pass_local_date: Option<String> = None;
        let mut next_retry_date: Option<String> = first.next_retry_date.clone();
        let mut repeat_error_count: u32 = 0;
        let mut last_attempt_utc: i64 = first.at_utc;
        let mut linked_card_id = first.linked_card_id.clone();
        let mut goal_ids: BTreeSet<String> = first.goal_ids.iter().cloned().collect();
        let mut evidence_ids: BTreeSet<String> = first.evidence_ids.iter().cloned().collect();
        let mut material_ids: BTreeSet<String> = first.material_ids.iter().cloned().collect();
        let mut is_private = false;

        let mut seen_event_ids: HashSet<&str> = HashSet::new();
        let mut seen_retries: HashSet<&str> = HashSet::new();

        for (ev, priv_flag) in &list {
            if !seen_event_ids.insert(ev.event_id.as_str()) {
                continue;
            }
            if let Some(retry_id) = ev.retry_attempt_id.as_deref() {
                if !seen_retries.insert(retry_id) {
                    continue;
                }
            }
            is_private |= *priv_flag;
            last_attempt_utc = last_attempt_utc.max(ev.at_utc);
            if ev.linked_card_id.is_some() {
                linked_card_id = ev.linked_card_id.clone();
            }
            for g in &ev.goal_ids {
                goal_ids.insert(g.clone());
            }
            for e in &ev.evidence_ids {
                evidence_ids.insert(e.clone());
            }
            for m in &ev.material_ids {
                material_ids.insert(m.clone());
            }
            if ev.custom_reason.is_some() {
                custom_reason = ev.custom_reason.clone();
            }

            match ev.kind {
                MistakeEventKind::Recorded => {
                    reason = ev.reason;
                    stage = MistakeStage::PendingRetry;
                    consecutive_independent_passes = 0;
                    if ev.next_retry_date.is_some() {
                        next_retry_date = ev.next_retry_date.clone();
                    }
                }
                MistakeEventKind::RetryPassed => {
                    if !ev.assisted {
                        // Cross-device same-day duplicate MUST NOT skip two stages (Section 5.1).
                        let distinct_day = last_pass_local_date
                            .as_deref()
                            .is_none_or(|prev| prev != ev.local_date.as_str());
                        if distinct_day {
                            consecutive_independent_passes =
                                consecutive_independent_passes.saturating_add(1);
                            last_pass_local_date = Some(ev.local_date.clone());
                        }
                        if consecutive_independent_passes >= 2 {
                            stage = MistakeStage::Mastered;
                            next_retry_date = None;
                        } else {
                            stage = MistakeStage::Consolidating;
                            next_retry_date = ev.next_retry_date.clone();
                        }
                    } else {
                        // Assisted pass does NOT advance mastery stage.
                        if stage == MistakeStage::Mastered {
                            stage = MistakeStage::Consolidating;
                        }
                        if ev.next_retry_date.is_some() {
                            next_retry_date = ev.next_retry_date.clone();
                        }
                    }
                }
                MistakeEventKind::RetryPartial => {
                    // Partial score does NOT advance consecutive independent passes.
                    if stage == MistakeStage::Mastered {
                        stage = MistakeStage::Consolidating;
                    }
                    if ev.next_retry_date.is_some() {
                        next_retry_date = ev.next_retry_date.clone();
                    }
                }
                MistakeEventKind::RetryFailed => {
                    stage = MistakeStage::PendingRetry;
                    consecutive_independent_passes = 0;
                    last_pass_local_date = None;
                    repeat_error_count = repeat_error_count.saturating_add(1);
                    if ev.next_retry_date.is_some() {
                        next_retry_date = ev.next_retry_date.clone();
                    }
                }
                MistakeEventKind::Deferred => {
                    if ev.next_retry_date.is_some() {
                        next_retry_date = ev.next_retry_date.clone();
                    }
                }
                MistakeEventKind::Archived => {
                    stage = MistakeStage::Archived;
                    next_retry_date = None;
                }
                MistakeEventKind::Restarted => {
                    stage = MistakeStage::PendingRetry;
                    consecutive_independent_passes = 0;
                    last_pass_local_date = None;
                    next_retry_date = ev
                        .next_retry_date
                        .clone()
                        .or_else(|| Some(ev.local_date.clone()));
                }
            }
        }

        summaries.push(MistakeSummary {
            mistake_id,
            page_id: first.page_id.clone(),
            origin_attempt_id: first.origin_attempt_id.clone(),
            item_id: first.item_id.clone(),
            parent_item_id: first.parent_item_id.clone(),
            prompt_preview: first.prompt_preview.clone(),
            stage,
            reason,
            custom_reason,
            consecutive_independent_passes,
            last_pass_local_date,
            next_retry_date,
            repeat_error_count,
            last_attempt_utc,
            linked_card_id,
            goal_ids: goal_ids.into_iter().collect(),
            evidence_ids: evidence_ids.into_iter().collect(),
            material_ids: material_ids.into_iter().collect(),
            is_private,
        });
    }

    // Sort: PendingRetry / Consolidating due earliest first, then repeat errors desc, then oldest last_attempt_utc.
    summaries.sort_by(|a, b| {
        let stage_rank = |s: MistakeStage| match s {
            MistakeStage::PendingRetry => 0,
            MistakeStage::Consolidating => 1,
            MistakeStage::Mastered => 2,
            MistakeStage::Archived => 3,
        };
        stage_rank(a.stage)
            .cmp(&stage_rank(b.stage))
            .then_with(|| b.repeat_error_count.cmp(&a.repeat_error_count))
            .then_with(|| a.last_attempt_utc.cmp(&b.last_attempt_utc))
            .then_with(|| a.mistake_id.cmp(&b.mistake_id))
    });
    summaries
}

impl IntelEngine {
    pub fn list_mistakes(&self, vault: &VaultStore, filter: &MistakeFilter) -> Vec<MistakeSummary> {
        let raw = vault.list_all_mistake_events();
        let mut list = project_mistakes(&raw);
        list.retain(|m| {
            if m.is_private && !filter.include_private {
                return false;
            }
            if let Some(gid) = filter.goal_id.as_deref() {
                if !m.goal_ids.iter().any(|g| g == gid) {
                    return false;
                }
            }
            if let Some(mid) = filter.material_id.as_deref() {
                if !m.material_ids.iter().any(|mat| mat == mid) {
                    return false;
                }
            }
            if let Some(reason) = filter.reason {
                if m.reason != reason {
                    return false;
                }
            }
            if let Some(stage) = filter.stage {
                if m.stage != stage {
                    return false;
                }
            }
            if let Some(due_before) = filter.due_on_or_before_date.as_deref() {
                let due = m
                    .next_retry_date
                    .as_deref()
                    .is_some_and(|d| d <= due_before);
                if !due {
                    return false;
                }
            }
            true
        });
        if let Some(limit) = filter.limit {
            list.truncate(limit.clamp(1, 500) as usize);
        }
        list
    }

    /// Converts actionable mistakes into planner candidates for `preview_day_plan`.
    pub fn planner_mistake_candidates(
        &self,
        vault: &VaultStore,
        local_date: &str,
    ) -> Vec<PlannerMistakeCandidate> {
        let raw = vault.list_all_mistake_events();
        project_mistakes(&raw)
            .into_iter()
            .filter(|m| matches!(m.stage, MistakeStage::PendingRetry | MistakeStage::Consolidating))
            .filter(|m| {
                m.next_retry_date
                    .as_deref()
                    .is_none_or(|d| d <= local_date)
            })
            .map(|m| {
                let due_today = m
                    .next_retry_date
                    .as_deref()
                    .is_some_and(|d| d <= local_date);
                PlannerMistakeCandidate {
                    mistake_id: m.mistake_id.clone(),
                    title: if m.is_private {
                        "Private mistake retry".into()
                    } else {
                        m.prompt_preview.clone()
                    },
                    estimated_seconds: DEFAULT_MISTAKE_SECONDS,
                    due_for_retry_today: due_today,
                    repeat_error_count: m.repeat_error_count,
                    last_attempt_utc: m.last_attempt_utc,
                    page_id: Some(m.page_id.clone()),
                    material_id: m.material_ids.first().cloned(),
                    source_hash: None,
                    goal_ids: m.goal_ids.clone(),
                    sources: m
                        .goal_ids
                        .iter()
                        .map(|g| PlannedTaskSource {
                            goal_id: g.clone(),
                            scope_kind: "mistake".into(),
                            object_id: m.mistake_id.clone(),
                            label: if m.is_private {
                                "Private".into()
                            } else {
                                m.prompt_preview.chars().take(48).collect()
                            },
                            is_private: m.is_private,
                        })
                        .collect(),
                    is_private: m.is_private,
                }
            })
            .collect()
    }

    /// Computes per-physical-page distinct `(exam_attempt_ids, open_mistake_ids)` for a material version.
    pub(crate) fn material_page_exam_metrics(
        &self,
        vault: &VaultStore,
        material_id: &str,
        source_hash: &str,
        allow_private: bool,
    ) -> BTreeMap<u32, (BTreeSet<String>, BTreeSet<(String, String)>)> {
        let mut out: BTreeMap<u32, (BTreeSet<String>, BTreeSet<(String, String)>)> = BTreeMap::new();
        let page_priv: BTreeMap<String, bool> = vault
            .list_pages()
            .into_iter()
            .map(|p| (p.meta.page_id, p.meta.is_private))
            .collect();

        let open_mistakes: HashSet<(String, String)> = project_mistakes(&vault.list_all_mistake_events())
            .into_iter()
            .filter(|m| matches!(m.stage, MistakeStage::PendingRetry | MistakeStage::Consolidating))
            .filter(|m| allow_private || !m.is_private)
            .map(|m| (m.origin_attempt_id, m.item_id))
            .collect();

        for rec in vault.list_exam_records(None) {
            let rec_priv = *page_priv.get(&rec.destination_page_id).unwrap_or(&false);
            if rec_priv && !allow_private {
                continue;
            }
            let ev_map: BTreeMap<&str, &salt_types::ExamEvidence> = rec
                .evidences
                .iter()
                .map(|e| (e.evidence_id.as_str(), e))
                .collect();
            let mut touched_pages_for_exam: BTreeSet<u32> = BTreeSet::new();
            for item in &rec.items {
                let mistake_key = (rec.attempt_id.clone(), item.item_id.clone());
                let is_open_mistake = open_mistakes.contains(&mistake_key);
                for eid in &item.evidence_ids {
                    if let Some(ev) = ev_map.get(eid.as_str()) {
                        if ev.material_id.as_deref() == Some(material_id)
                            && ev.source_hash.as_deref() == Some(source_hash)
                        {
                            if let Some(pidx) = ev.page_index {
                                touched_pages_for_exam.insert(pidx);
                                if is_open_mistake {
                                    out.entry(pidx).or_default().1.insert(mistake_key.clone());
                                }
                            }
                        }
                    }
                }
            }
            for pidx in touched_pages_for_exam {
                out.entry(pidx).or_default().0.insert(rec.attempt_id.clone());
            }
        }
        out
    }

    /// Lists `ExamItem` & `Mistake` backlinks for a material (deduplicated by `attempt_id + item_id`).
    pub fn list_exam_material_backlinks(
        &self,
        vault: &VaultStore,
        request: &ListMaterialBacklinksRequest,
    ) -> Vec<MaterialBacklinkItem> {
        let want_exam = request.kind.is_none() || request.kind == Some(BacklinkObjectKind::ExamItem);
        let want_mistake = request.kind.is_none() || request.kind == Some(BacklinkObjectKind::Mistake);
        if !want_exam && !want_mistake {
            return Vec::new();
        }
        let page_meta: BTreeMap<String, (String, bool)> = vault
            .list_pages()
            .into_iter()
            .map(|p| (p.meta.page_id, (p.meta.title, p.meta.is_private)))
            .collect();
        let mistakes = project_mistakes(&vault.list_all_mistake_events());
        let mistake_by_key: BTreeMap<(String, String), &MistakeSummary> = mistakes
            .iter()
            .map(|m| ((m.origin_attempt_id.clone(), m.item_id.clone()), m))
            .collect();

        let mut seen: HashSet<(BacklinkObjectKind, String, String)> = HashSet::new();
        let mut items = Vec::new();

        for rec in vault.list_exam_records(None) {
            let (page_title, is_priv) = page_meta
                .get(&rec.destination_page_id)
                .cloned()
                .unwrap_or_else(|| ("Exam".into(), false));
            if is_priv && !request.include_private {
                continue;
            }
            let ev_map: BTreeMap<&str, &salt_types::ExamEvidence> = rec
                .evidences
                .iter()
                .map(|e| (e.evidence_id.as_str(), e))
                .collect();
            for item in &rec.items {
                let mut occs = Vec::new();
                let mut has_stale = false;
                for (idx, eid) in item.evidence_ids.iter().enumerate() {
                    let Some(ev) = ev_map.get(eid.as_str()) else {
                        continue;
                    };
                    if ev.material_id.as_deref() != Some(request.material_id.as_str()) {
                        continue;
                    }
                    if let Some(want_page) = request.page_index {
                        if ev.page_index != Some(want_page) {
                            continue;
                        }
                    }
                    if let Some(want_ref) = request.ref_id.as_deref() {
                        if ev.ref_id.as_deref() != Some(want_ref) {
                            continue;
                        }
                    }
                    let is_stale = request
                        .source_hash
                        .as_deref()
                        .is_some_and(|sh| ev.source_hash.as_deref() != Some(sh));
                    has_stale |= is_stale;
                    occs.push(BacklinkOccurrence {
                        occurrence: idx as u32,
                        ref_id: ev.ref_id.clone(),
                        page_index: ev.page_index,
                        source_hash: ev.source_hash.clone(),
                        char_offset: None,
                        anchor_kind: None,
                        snippet: ev.excerpt.clone(),
                        is_stale,
                    });
                }
                if occs.is_empty() {
                    continue;
                }
                let composite_id = format!("{}:{}", rec.attempt_id, item.item_id);
                if want_exam
                    && seen.insert((
                        BacklinkObjectKind::ExamItem,
                        rec.attempt_id.clone(),
                        item.item_id.clone(),
                    ))
                {
                    items.push(MaterialBacklinkItem {
                        object_kind: BacklinkObjectKind::ExamItem,
                        object_id: composite_id.clone(),
                        from_page_id: rec.destination_page_id.clone(),
                        from_page_title: page_title.clone(),
                        from_doc_id: None,
                        title: rec.paper_title.clone(),
                        summary: item.prompt.chars().take(160).collect(),
                        is_private_source: is_priv,
                        has_stale_ref: has_stale,
                        occurrence_count: occs.len() as u32,
                        occurrences: occs.clone(),
                        updated_at_utc: rec.committed_at_utc,
                        is_due: None,
                        is_leech: None,
                        annotation_kind: None,
                        stroke_count: None,
                    });
                }
                if want_mistake {
                    if let Some(mst) =
                        mistake_by_key.get(&(rec.attempt_id.clone(), item.item_id.clone()))
                    {
                        if seen.insert((
                            BacklinkObjectKind::Mistake,
                            rec.attempt_id.clone(),
                            item.item_id.clone(),
                        )) {
                            items.push(MaterialBacklinkItem {
                                object_kind: BacklinkObjectKind::Mistake,
                                object_id: mst.mistake_id.clone(),
                                from_page_id: rec.destination_page_id.clone(),
                                from_page_title: page_title.clone(),
                                from_doc_id: None,
                                title: format!("Mistake: {}", rec.paper_title),
                                summary: mst.prompt_preview.clone(),
                                is_private_source: is_priv,
                                has_stale_ref: has_stale,
                                occurrence_count: occs.len() as u32,
                                occurrences: occs,
                                updated_at_utc: mst.last_attempt_utc,
                                is_due: Some(matches!(
                                    mst.stage,
                                    MistakeStage::PendingRetry | MistakeStage::Consolidating
                                )),
                                is_leech: Some(mst.repeat_error_count >= 2),
                                annotation_kind: None,
                                stroke_count: None,
                            });
                        }
                    }
                }
            }
        }
        items
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::MistakeReason;

    fn mk_evt(
        id: &str,
        kind: MistakeEventKind,
        date: &str,
        next: Option<&str>,
        assisted: bool,
        retry_id: Option<&str>,
        at: i64,
    ) -> (MistakeEvent, bool) {
        (
            MistakeEvent {
                event_id: id.into(),
                mistake_id: "mst_1".into(),
                page_id: "p1".into(),
                origin_attempt_id: "att_0".into(),
                item_id: "q3".into(),
                retry_attempt_id: retry_id.map(str::to_string),
                parent_item_id: None,
                kind,
                reason: MistakeReason::ConceptUnclear,
                custom_reason: None,
                assisted,
                local_date: date.into(),
                next_retry_date: next.map(str::to_string),
                awarded_points_milli: if kind == MistakeEventKind::RetryPassed {
                    20_000
                } else {
                    0
                },
                max_points_milli: 20_000,
                linked_card_id: None,
                goal_ids: vec!["g1".into()],
                evidence_ids: vec!["ev1".into()],
                material_ids: vec!["mat1".into()],
                prompt_preview: "Explain TCP slow start".into(),
                at_utc: at,
            },
            false,
        )
    }

    #[test]
    fn mistake_stage_progression_dedup_same_day_assisted_and_fail_reset() {
        // 1. Initial miss -> PendingRetry (next day)
        let e0 = mk_evt("e0", MistakeEventKind::Recorded, "2026-12-18", Some("2026-12-19"), false, None, 100);
        // 2. Assisted pass -> stays PendingRetry
        let e1 = mk_evt("e1", MistakeEventKind::RetryPassed, "2026-12-19", Some("2026-12-20"), true, Some("r1"), 200);
        // 3. First independent pass -> Consolidating (3 days later)
        let e2 = mk_evt("e2", MistakeEventKind::RetryPassed, "2026-12-19", Some("2026-12-22"), false, Some("r2"), 300);
        // 4. Cross-device same-day pass -> MUST NOT jump to Mastered!
        let e3 = mk_evt("e3", MistakeEventKind::RetryPassed, "2026-12-19", Some("2026-12-22"), false, Some("r3"), 400);

        let mid = project_mistakes(&[e0.clone(), e1.clone(), e2.clone(), e3.clone()]);
        assert_eq!(mid[0].stage, MistakeStage::Consolidating);
        assert_eq!(mid[0].consecutive_independent_passes, 1);

        // 5. Second independent pass on a DIFFERENT date -> Mastered!
        let e4 = mk_evt("e4", MistakeEventKind::RetryPassed, "2026-12-22", None, false, Some("r4"), 500);
        let mastered = project_mistakes(&[e0.clone(), e1.clone(), e2.clone(), e3.clone(), e4.clone()]);
        assert_eq!(mastered[0].stage, MistakeStage::Mastered);
        assert_eq!(mastered[0].consecutive_independent_passes, 2);

        // 6. RetryFailed resets back to PendingRetry and increments repeat_error_count!
        let e5 = mk_evt("e5", MistakeEventKind::RetryFailed, "2026-12-25", Some("2026-12-26"), false, Some("r5"), 600);
        let failed = project_mistakes(&[e0, e1, e2, e3, e4, e5]);
        assert_eq!(failed[0].stage, MistakeStage::PendingRetry);
        assert_eq!(failed[0].consecutive_independent_passes, 0);
        assert_eq!(failed[0].repeat_error_count, 1);
    }
}
