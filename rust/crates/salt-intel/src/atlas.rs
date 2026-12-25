use crate::{compute_retrievability, db_error, is_leech_card, IntelEngine};
use rusqlite::{params, Connection};
use salt_crdt::VaultStore;
use salt_types::{
    normalize_page_ranges, now_utc_ms, AtlasAggregateMetrics, AtlasPageCardItem, AtlasPageDetail,
    AtlasPageSummary, AtlasRangeSummary, AtlasReasonCode, AtlasStatus, BacklinkObjectKind,
    FsrsCardState, MaterialAtlasRequest, MaterialAtlasSummary, NamedPageRange, PageRange,
    SaltError, SaltResult,
};
use std::collections::{BTreeMap, BTreeSet, HashMap, HashSet};
use std::sync::atomic::Ordering;

pub const FOCUS_RETRIEVABILITY_THRESHOLD: f64 = 0.70;
pub const STABLE_RETRIEVABILITY_THRESHOLD: f64 = 0.90;

#[derive(Debug, Clone)]
pub(crate) struct LinkedAtlasCard {
    pub card_id: String,
    pub page_id: String,
    pub front: String,
    pub fsrs: Option<FsrsCardState>,
    pub page_indices: BTreeSet<u32>,
    pub refs_by_page: BTreeMap<u32, Vec<String>>,
}

#[derive(Debug, Clone)]
pub(crate) struct RecallPageActivity {
    pub recall_id: String,
    pub updated_at_utc: i64,
    pub assisted: bool,
    pub adopted_missing_count: u32,
    pub created_card_count: u32,
}

#[derive(Debug, Clone, Default)]
pub(crate) struct PageActivity {
    pub annotation_count: u32,
    pub ink_stroke_count: u32,
    pub recall_count: u32,
    pub last_recall_utc: Option<i64>,
    pub last_recall_assisted: Option<bool>,
    pub adopted_missing_count: u32,
    pub recall_created_card_count: u32,
    pub exam_count: u32,
    pub open_mistake_count: u32,
    pub exam_ids: BTreeSet<String>,
    pub open_mistake_ids: BTreeSet<(String, String)>,
    pub recalls: Vec<RecallPageActivity>,
}

pub(crate) fn page_in_ranges(page_index: u32, ranges: &[PageRange]) -> bool {
    if ranges.is_empty() {
        return true;
    }
    ranges
        .iter()
        .any(|r| page_index >= r.start_page && page_index <= r.end_page)
}

/// Shared filter used identically by Salt Atlas metrics, page detail, and `ReviewScope::Material`.
pub(crate) fn load_material_scoped_cards(
    conn: &Connection,
    vault: &VaultStore,
    material_id: &str,
    source_hash: &str,
    page_ranges: &[PageRange],
    include_private: bool,
) -> SaltResult<(Vec<LinkedAtlasCard>, BTreeMap<u32, PageActivity>, bool)> {
    let normalized_ranges = if page_ranges.is_empty() {
        Vec::new()
    } else {
        normalize_page_ranges(page_ranges, None)?
    };

    let material_view = vault.find_material_view(material_id).ok().flatten();
    let owner_is_private = material_view
        .as_ref()
        .map(|v| v.page_is_private)
        .unwrap_or(false);
    let allow_private = include_private || owner_is_private;
    let pending_sync = material_view
        .as_ref()
        .map(|v| {
            v.material.storage_mode == salt_types::MaterialStorageMode::VaultAsset
                && v.material
                    .asset_rel_path
                    .as_deref()
                    .map(|rel| {
                        vault
                            .asset_abs_path_checked(rel)
                            .map(|path| !path.is_file())
                            .unwrap_or(true)
                    })
                    .unwrap_or(true)
        })
        .unwrap_or(false);

    // Fetch distinct (from_page_id, card_id, page_index, ref_id) from material_mentions JOIN material_anchors
    let mut stmt = conn
        .prepare(
            "SELECT m.from_page_id, m.object_id, a.page_index, a.ref_id
             FROM material_mentions m
             JOIN material_anchors a
               ON a.material_id = m.material_id AND a.ref_id = m.ref_id
             WHERE m.object_kind = ?1
               AND m.material_id = ?2
               AND a.source_hash = ?3
             ORDER BY m.object_id ASC, a.page_index ASC, m.occurrence ASC",
        )
        .map_err(db_error)?;
    let rows = stmt
        .query_map(
            params![
                BacklinkObjectKind::Flashcard.as_str(),
                material_id,
                source_hash
            ],
            |row| {
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, String>(1)?,
                    row.get::<_, i64>(2)?,
                    row.get::<_, String>(3)?,
                ))
            },
        )
        .map_err(db_error)?;

    let mut raw_links: BTreeMap<String, (String, BTreeMap<u32, Vec<String>>)> = BTreeMap::new();
    let mut page_privacy_cache: HashMap<String, Option<bool>> = HashMap::new();
    let mut page_cards_cache: HashMap<String, HashMap<String, (String, bool)>> = HashMap::new();

    for row in rows {
        let (from_page_id, card_id, page_idx_raw, ref_id) = row.map_err(db_error)?;
        let Ok(page_idx) = u32::try_from(page_idx_raw) else {
            continue;
        };
        if !page_in_ranges(page_idx, &normalized_ranges) {
            continue;
        }
        // Check live page & privacy directly against Vault truth.
        let is_private = *page_privacy_cache
            .entry(from_page_id.clone())
            .or_insert_with(|| {
                vault
                    .get_page_study_projection(&from_page_id)
                    .ok()
                    .filter(|p| !p.deleted)
                    .map(|p| p.is_private)
            });
        let Some(page_priv) = is_private else {
            continue;
        };
        if page_priv && !allow_private {
            continue;
        }
        let cards_map = page_cards_cache
            .entry(from_page_id.clone())
            .or_insert_with(|| {
                vault
                    .get_page_study_projection(&from_page_id)
                    .ok()
                    .map(|p| {
                        p.cards
                            .into_iter()
                            .map(|c| (c.card_id, (c.front, c.archived)))
                            .collect()
                    })
                    .unwrap_or_default()
            });
        let Some((_, archived)) = cards_map.get(&card_id) else {
            continue;
        };
        if *archived {
            continue;
        }
        let entry = raw_links
            .entry(card_id)
            .or_insert_with(|| (from_page_id, BTreeMap::new()));
        let refs = entry.1.entry(page_idx).or_default();
        if !refs.contains(&ref_id) {
            refs.push(ref_id);
        }
    }

    // Load FSRS rows only for linked cards.
    let mut fsrs_stmt = conn
        .prepare(
            "SELECT card_id, page_id, anchor_halo_id, front, back, stability, difficulty,
                    reps, lapses, state, last_review_utc, due_at_utc, archived
             FROM fsrs_card_state
             WHERE card_id = ?1",
        )
        .map_err(db_error)?;

    let mut linked_cards = Vec::with_capacity(raw_links.len());
    for (card_id, (from_page_id, refs_by_page)) in raw_links {
        let mut fsrs_opt: Option<FsrsCardState> = None;
        let mut rows = fsrs_stmt.query([&card_id]).map_err(db_error)?;
        if let Some(row) = rows.next().map_err(db_error)? {
            let archived_flag: i64 = row.get(12).map_err(db_error)?;
            if archived_flag != 0 {
                continue;
            }
            fsrs_opt = Some(FsrsCardState {
                card_id: row.get(0).map_err(db_error)?,
                page_id: row.get(1).map_err(db_error)?,
                anchor_halo_id: row.get(2).map_err(db_error)?,
                front: row.get(3).map_err(db_error)?,
                back: row.get(4).map_err(db_error)?,
                stability: row.get(5).map_err(db_error)?,
                difficulty: row.get(6).map_err(db_error)?,
                reps: row.get::<_, i64>(7).map_err(db_error)? as u32,
                lapses: row.get::<_, i64>(8).map_err(db_error)? as u32,
                state: row.get::<_, i64>(9).map_err(db_error)? as u8,
                last_review_utc: row.get(10).map_err(db_error)?,
                due_at_utc: row.get(11).map_err(db_error)?,
            });
        }
        let front = fsrs_opt
            .as_ref()
            .map(|f| f.front.clone())
            .or_else(|| {
                page_cards_cache
                    .get(&from_page_id)
                    .and_then(|m| m.get(&card_id))
                    .map(|(front, _)| front.clone())
            })
            .unwrap_or_default();
        let page_indices: BTreeSet<u32> = refs_by_page.keys().copied().collect();
        linked_cards.push(LinkedAtlasCard {
            card_id,
            page_id: from_page_id,
            front,
            fsrs: fsrs_opt,
            page_indices,
            refs_by_page,
        });
    }

    // Gather non-card study activity (annotations, ink pages, recalls) per physical page for this version.
    let mut activity: BTreeMap<u32, PageActivity> = BTreeMap::new();
    if let Some(view) = material_view.as_ref() {
        if let Ok(proj) = vault.get_page_study_projection(&view.material.page_id) {
            if !proj.deleted {
                for ann in &proj.pdf_annotations {
                    if let Some(source) = proj.material_source_refs.get(&ann.ref_id) {
                        if source.material_id == material_id
                            && source.source_hash == source_hash
                            && page_in_ranges(source.page_index, &normalized_ranges)
                        {
                            activity.entry(source.page_index).or_default().annotation_count += 1;
                        }
                    }
                }
                for ink in &proj.pdf_ink {
                    if ink.material_id == material_id
                        && ink.source_hash == source_hash
                        && page_in_ranges(ink.page_index, &normalized_ranges)
                    {
                        activity.entry(ink.page_index).or_default().ink_stroke_count +=
                            ink.stroke_count;
                    }
                }
                for recall in &proj.recalls {
                    if recall.material_id == material_id && recall.source_hash == source_hash {
                        for &p in &recall.page_indices {
                            if page_in_ranges(p, &normalized_ranges) {
                                let act = activity.entry(p).or_default();
                                act.recall_count += 1;
                                act.adopted_missing_count += recall.adopted_missing_count;
                                act.recall_created_card_count += recall.created_card_count;
                                act.recalls.push(RecallPageActivity {
                                    recall_id: recall.recall_id.clone(),
                                    updated_at_utc: recall.updated_at_utc,
                                    assisted: recall.assisted,
                                    adopted_missing_count: recall.adopted_missing_count,
                                    created_card_count: recall.created_card_count,
                                });
                                if act
                                    .last_recall_utc
                                    .map(|prev| recall.updated_at_utc >= prev)
                                    .unwrap_or(true)
                                {
                                    act.last_recall_utc = Some(recall.updated_at_utc);
                                    act.last_recall_assisted = Some(recall.assisted);
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    Ok((linked_cards, activity, pending_sync))
}

fn evaluate_card_retrievability(
    fsrs: &FsrsCardState,
    as_of_utc_ms: i64,
) -> (Option<f64>, bool) {
    if fsrs.last_review_utc.is_none() {
        return (None, false);
    }
    if !fsrs.stability.is_finite() || fsrs.stability <= 0.0 {
        return (None, true);
    }
    let r = compute_retrievability(fsrs.stability, fsrs.last_review_utc, as_of_utc_ms);
    if !r.is_finite() {
        return (None, true);
    }
    (Some(r.clamp(0.0, 1.0)), false)
}

fn classify_status(
    pending_sync: bool,
    state_refresh_needed: bool,
    index_refresh_pending: bool,
    linked_card_count: u32,
    assessed_card_count: u32,
    unpracticed_card_count: u32,
    due_card_count: u32,
    leech_card_count: u32,
    min_retrievability: Option<f64>,
    has_annotations_or_ink: bool,
) -> (AtlasStatus, Vec<AtlasReasonCode>) {
    let mut reasons = Vec::new();
    if pending_sync || state_refresh_needed {
        if pending_sync {
            reasons.push(AtlasReasonCode::PendingSync);
        }
        if state_refresh_needed {
            reasons.push(AtlasReasonCode::StateRefreshNeeded);
        }
        if index_refresh_pending {
            reasons.push(AtlasReasonCode::IndexRefreshPending);
        }
        return (AtlasStatus::Incomplete, reasons);
    }

    if assessed_card_count == 0 {
        if unpracticed_card_count > 0 {
            reasons.push(AtlasReasonCode::HasUnpracticedCards);
        } else if linked_card_count == 0 && has_annotations_or_ink {
            reasons.push(AtlasReasonCode::HasAnnotationsOnly);
        } else {
            reasons.push(AtlasReasonCode::NoReviewsYet);
        }
        return (AtlasStatus::Unassessed, reasons);
    }

    let low_r = min_retrievability
        .map(|r| r < FOCUS_RETRIEVABILITY_THRESHOLD)
        .unwrap_or(false);
    if leech_card_count > 0 || low_r {
        if leech_card_count > 0 {
            reasons.push(AtlasReasonCode::HasLeechCard);
        }
        if low_r {
            reasons.push(AtlasReasonCode::LowRetrievability);
        }
        if due_card_count > 0 {
            reasons.push(AtlasReasonCode::HasDueCards);
        }
        return (AtlasStatus::FocusReview, reasons);
    }

    if due_card_count > 0 {
        reasons.push(AtlasReasonCode::HasDueCards);
        return (AtlasStatus::DueReview, reasons);
    }

    let high_r = min_retrievability
        .map(|r| r >= STABLE_RETRIEVABILITY_THRESHOLD)
        .unwrap_or(false);
    if unpracticed_card_count == 0 && high_r {
        reasons.push(AtlasReasonCode::HighRetrievability);
        return (AtlasStatus::RecentlyStable, reasons);
    }

    reasons.push(AtlasReasonCode::InProgress);
    (AtlasStatus::Learning, reasons)
}

/// Pure deterministic Atlas aggregation (shared across runtime and unit tests).
pub(crate) fn aggregate_atlas(
    material_id: &str,
    source_hash: &str,
    total_pages: Option<u32>,
    selected_ranges: &[PageRange],
    named_ranges: &[NamedPageRange],
    as_of_utc_ms: i64,
    cards: &[LinkedAtlasCard],
    activity: &BTreeMap<u32, PageActivity>,
    index_refresh_pending: bool,
    pending_sync: bool,
) -> MaterialAtlasSummary {
    // Collect all page indices to represent.
    let mut page_set: BTreeSet<u32> = BTreeSet::new();
    if let Some(total) = total_pages {
        for p in 0..total {
            page_set.insert(p);
        }
    }
    for card in cards {
        for &p in &card.page_indices {
            page_set.insert(p);
        }
    }
    for &p in activity.keys() {
        page_set.insert(p);
    }

    // Index cards per page (already deduplicated per card via BTreeSet).
    let mut cards_by_page: BTreeMap<u32, Vec<&LinkedAtlasCard>> = BTreeMap::new();
    for card in cards {
        for &p in &card.page_indices {
            cards_by_page.entry(p).or_default().push(card);
        }
    }

    let mut page_summaries = Vec::with_capacity(page_set.len());
    for &p in &page_set {
        let page_cards = cards_by_page.get(&p).map(Vec::as_slice).unwrap_or(&[]);
        let act = activity.get(&p);
        page_summaries.push(build_page_summary(
            p,
            page_cards,
            act,
            as_of_utc_ms,
            index_refresh_pending,
            pending_sync,
        ));
    }

    let whole = build_aggregate_metrics(
        total_pages,
        None,
        cards,
        activity,
        as_of_utc_ms,
        index_refresh_pending,
        pending_sync,
    );

    let selected_scope = if selected_ranges.is_empty() {
        None
    } else {
        Some(build_aggregate_metrics(
            count_pages_in_ranges(selected_ranges, total_pages),
            Some(selected_ranges),
            cards,
            activity,
            as_of_utc_ms,
            index_refresh_pending,
            pending_sync,
        ))
    };

    let mut range_summaries = Vec::with_capacity(named_ranges.len());
    for named in named_ranges {
        let norm = normalize_page_ranges(&named.ranges, total_pages).unwrap_or_else(|_| named.ranges.clone());
        let metrics = build_aggregate_metrics(
            count_pages_in_ranges(&norm, total_pages),
            Some(&norm),
            cards,
            activity,
            as_of_utc_ms,
            index_refresh_pending,
            pending_sync,
        );
        range_summaries.push(AtlasRangeSummary {
            name: named.name.clone(),
            ranges: norm,
            metrics,
        });
    }

    let mut priority: Vec<&AtlasPageSummary> = page_summaries
        .iter()
        .filter(|p| {
            matches!(p.status, AtlasStatus::FocusReview | AtlasStatus::DueReview)
                || (p.status == AtlasStatus::Learning
                    && p.min_retrievability.map(|r| r < 0.85).unwrap_or(false))
        })
        .collect();
    priority.sort_by(|a, b| {
        status_urgency(a.status)
            .cmp(&status_urgency(b.status))
            .then_with(|| b.leech_card_count.cmp(&a.leech_card_count))
            .then_with(|| {
                a.min_retrievability
                    .unwrap_or(1.0)
                    .total_cmp(&b.min_retrievability.unwrap_or(1.0))
            })
            .then_with(|| b.due_card_count.cmp(&a.due_card_count))
            .then_with(|| a.page_index.cmp(&b.page_index))
    });
    let priority_pages = priority.into_iter().map(|p| p.page_index).collect();

    MaterialAtlasSummary {
        material_id: material_id.to_owned(),
        source_hash: source_hash.to_owned(),
        as_of_utc_ms,
        whole,
        selected_scope,
        named_ranges: range_summaries,
        pages: page_summaries,
        priority_pages,
        index_refresh_pending,
        pending_sync,
    }
}

fn status_urgency(status: AtlasStatus) -> u8 {
    match status {
        AtlasStatus::FocusReview => 0,
        AtlasStatus::DueReview => 1,
        AtlasStatus::Learning => 2,
        AtlasStatus::Incomplete => 3,
        AtlasStatus::Unassessed => 4,
        AtlasStatus::RecentlyStable => 5,
    }
}

fn count_pages_in_ranges(ranges: &[PageRange], total_pages: Option<u32>) -> Option<u32> {
    if ranges.is_empty() {
        return total_pages;
    }
    let norm = normalize_page_ranges(ranges, total_pages).ok()?;
    let count: u64 = norm
        .iter()
        .map(|r| (r.end_page as u64) - (r.start_page as u64) + 1)
        .sum();
    u32::try_from(count).ok()
}

fn build_page_summary(
    page_index: u32,
    page_cards: &[&LinkedAtlasCard],
    activity: Option<&PageActivity>,
    as_of_utc_ms: i64,
    index_refresh_pending: bool,
    pending_sync: bool,
) -> AtlasPageSummary {
    let mut seen: HashSet<&str> = HashSet::new();
    let mut linked_card_count = 0u32;
    let mut assessed_card_count = 0u32;
    let mut unpracticed_card_count = 0u32;
    let mut due_card_count = 0u32;
    let mut leech_card_count = 0u32;
    let mut r_sum = 0.0f64;
    let mut r_samples = 0u32;
    let mut min_r: Option<f64> = None;
    let mut risk_card_ids = Vec::new();
    let mut state_refresh_needed = false;

    for card in page_cards {
        if !seen.insert(&card.card_id) {
            continue;
        }
        linked_card_count += 1;
        let Some(fsrs) = card.fsrs.as_ref() else {
            state_refresh_needed = true;
            continue;
        };
        if fsrs.due_at_utc <= as_of_utc_ms {
            due_card_count += 1;
        }
        let leech = is_leech_card(fsrs.reps, fsrs.lapses, fsrs.difficulty);
        if leech {
            leech_card_count += 1;
        }
        let (r_opt, invalid_state) = evaluate_card_retrievability(fsrs, as_of_utc_ms);
        if invalid_state {
            state_refresh_needed = true;
        }
        if fsrs.last_review_utc.is_none() {
            unpracticed_card_count += 1;
        } else if let Some(r) = r_opt {
            assessed_card_count += 1;
            r_sum += r;
            r_samples += 1;
            min_r = Some(min_r.map(|m| m.min(r)).unwrap_or(r));
            if leech || r < FOCUS_RETRIEVABILITY_THRESHOLD {
                risk_card_ids.push(card.card_id.clone());
            }
        } else if leech {
            risk_card_ids.push(card.card_id.clone());
        }
    }

    let annotation_count = activity.map(|a| a.annotation_count).unwrap_or(0);
    let ink_stroke_count = activity.map(|a| a.ink_stroke_count).unwrap_or(0);
    let recall_count = activity.map(|a| a.recall_count).unwrap_or(0);
    let last_recall_utc = activity.and_then(|a| a.last_recall_utc);
    let last_recall_assisted = activity.and_then(|a| a.last_recall_assisted);
    let adopted_missing_count = activity.map(|a| a.adopted_missing_count).unwrap_or(0);
    let recall_created_card_count = activity.map(|a| a.recall_created_card_count).unwrap_or(0);

    let (status, reasons) = classify_status(
        pending_sync,
        state_refresh_needed,
        index_refresh_pending,
        linked_card_count,
        assessed_card_count,
        unpracticed_card_count,
        due_card_count,
        leech_card_count,
        min_r,
        annotation_count > 0 || ink_stroke_count > 0,
    );

    AtlasPageSummary {
        page_index,
        status,
        reasons,
        linked_card_count,
        assessed_card_count,
        unpracticed_card_count,
        due_card_count,
        leech_card_count,
        estimated_retrievability: if r_samples > 0 {
            Some((r_sum / r_samples as f64) as f32)
        } else {
            None
        },
        retrievability_sample_count: r_samples,
        min_retrievability: min_r.map(|v| v as f32),
        risk_card_ids,
        annotation_count,
        ink_stroke_count,
        recall_count,
        last_recall_utc,
        last_recall_assisted,
        adopted_missing_count,
        recall_created_card_count,
        exam_count: activity.map(|a| a.exam_count).unwrap_or(0),
        open_mistake_count: activity.map(|a| a.open_mistake_count).unwrap_or(0),
        state_refresh_needed,
    }
}

fn build_aggregate_metrics(
    total_pages: Option<u32>,
    scope_ranges: Option<&[PageRange]>,
    cards: &[LinkedAtlasCard],
    activity: &BTreeMap<u32, PageActivity>,
    as_of_utc_ms: i64,
    index_refresh_pending: bool,
    pending_sync: bool,
) -> AtlasAggregateMetrics {
    let mut linked_pages: BTreeSet<u32> = BTreeSet::new();
    let mut assessed_pages: BTreeSet<u32> = BTreeSet::new();
    let mut distinct_cards: BTreeMap<&str, &LinkedAtlasCard> = BTreeMap::new();

    for card in cards {
        let mut matched_any = false;
        for &p in &card.page_indices {
            if scope_ranges.map(|r| page_in_ranges(p, r)).unwrap_or(true) {
                matched_any = true;
                linked_pages.insert(p);
                if card
                    .fsrs
                    .as_ref()
                    .and_then(|f| f.last_review_utc)
                    .is_some()
                {
                    assessed_pages.insert(p);
                }
            }
        }
        if matched_any {
            distinct_cards.insert(&card.card_id, card);
        }
    }

    let mut distinct_card_count = 0u32;
    let mut assessed_card_count = 0u32;
    let mut unpracticed_card_count = 0u32;
    let mut due_card_count = 0u32;
    let mut leech_card_count = 0u32;
    let mut r_sum = 0.0f64;
    let mut r_samples = 0u32;
    let mut min_r: Option<f64> = None;
    let mut risk_card_ids = Vec::new();
    let mut state_refresh_needed = false;

    for card in distinct_cards.values() {
        distinct_card_count += 1;
        let Some(fsrs) = card.fsrs.as_ref() else {
            state_refresh_needed = true;
            continue;
        };
        if fsrs.due_at_utc <= as_of_utc_ms {
            due_card_count += 1;
        }
        let leech = is_leech_card(fsrs.reps, fsrs.lapses, fsrs.difficulty);
        if leech {
            leech_card_count += 1;
        }
        let (r_opt, invalid_state) = evaluate_card_retrievability(fsrs, as_of_utc_ms);
        if invalid_state {
            state_refresh_needed = true;
        }
        if fsrs.last_review_utc.is_none() {
            unpracticed_card_count += 1;
        } else if let Some(r) = r_opt {
            assessed_card_count += 1;
            r_sum += r;
            r_samples += 1;
            min_r = Some(min_r.map(|m| m.min(r)).unwrap_or(r));
            if leech || r < FOCUS_RETRIEVABILITY_THRESHOLD {
                risk_card_ids.push(card.card_id.clone());
            }
        } else if leech {
            risk_card_ids.push(card.card_id.clone());
        }
    }

    let mut annotation_page_count = 0u32;
    let mut recall_count = 0u32;
    let mut last_recall_utc: Option<i64> = None;
    let mut last_recall_assisted: Option<bool> = None;
    let mut adopted_missing_count = 0u32;
    let mut recall_created_card_count = 0u32;
    let mut seen_recalls: HashSet<&str> = HashSet::new();

    for (&p, act) in activity {
        if !scope_ranges.map(|r| page_in_ranges(p, r)).unwrap_or(true) {
            continue;
        }
        if act.annotation_count > 0 || act.ink_stroke_count > 0 {
            annotation_page_count += 1;
        }
        if !act.recalls.is_empty() {
            for r in &act.recalls {
                if seen_recalls.insert(r.recall_id.as_str()) {
                    recall_count += 1;
                    adopted_missing_count += r.adopted_missing_count;
                    recall_created_card_count += r.created_card_count;
                    if last_recall_utc
                        .map(|prev| r.updated_at_utc >= prev)
                        .unwrap_or(true)
                    {
                        last_recall_utc = Some(r.updated_at_utc);
                        last_recall_assisted = Some(r.assisted);
                    }
                }
            }
        } else {
            recall_count += act.recall_count;
            adopted_missing_count += act.adopted_missing_count;
            recall_created_card_count += act.recall_created_card_count;
            if let Some(ts) = act.last_recall_utc {
                if last_recall_utc.map(|prev| ts >= prev).unwrap_or(true) {
                    last_recall_utc = Some(ts);
                    last_recall_assisted = act.last_recall_assisted;
                }
            }
        }
    }

    let (status, reasons) = classify_status(
        pending_sync,
        state_refresh_needed,
        index_refresh_pending,
        distinct_card_count,
        assessed_card_count,
        unpracticed_card_count,
        due_card_count,
        leech_card_count,
        min_r,
        annotation_page_count > 0,
    );

    AtlasAggregateMetrics {
        status,
        reasons,
        total_pages,
        linked_page_count: linked_pages.len() as u32,
        assessed_page_count: assessed_pages.len() as u32,
        distinct_card_count,
        assessed_card_count,
        unpracticed_card_count,
        due_card_count,
        leech_card_count,
        estimated_retrievability: if r_samples > 0 {
            Some((r_sum / r_samples as f64) as f32)
        } else {
            None
        },
        retrievability_sample_count: r_samples,
        min_retrievability: min_r.map(|v| v as f32),
        risk_card_ids,
        annotation_page_count,
        recall_count,
        last_recall_utc,
        last_recall_assisted,
        adopted_missing_count,
        recall_created_card_count,
        exam_count: {
            let mut seen_exams: BTreeSet<&str> = BTreeSet::new();
            let mut fallback_sum = 0u32;
            for (p, a) in activity {
                if !scope_ranges.map(|r| page_in_ranges(*p, r)).unwrap_or(true) {
                    continue;
                }
                if !a.exam_ids.is_empty() {
                    for id in &a.exam_ids {
                        seen_exams.insert(id.as_str());
                    }
                } else {
                    fallback_sum = fallback_sum.saturating_add(a.exam_count);
                }
            }
            if seen_exams.is_empty() {
                fallback_sum
            } else {
                seen_exams.len() as u32
            }
        },
        open_mistake_count: {
            let mut seen_mistakes: BTreeSet<(&str, &str)> = BTreeSet::new();
            let mut fallback_sum = 0u32;
            for (p, a) in activity {
                if !scope_ranges.map(|r| page_in_ranges(*p, r)).unwrap_or(true) {
                    continue;
                }
                if !a.open_mistake_ids.is_empty() {
                    for (att, item) in &a.open_mistake_ids {
                        seen_mistakes.insert((att.as_str(), item.as_str()));
                    }
                } else {
                    fallback_sum = fallback_sum.saturating_add(a.open_mistake_count);
                }
            }
            if seen_mistakes.is_empty() {
                fallback_sum
            } else {
                seen_mistakes.len() as u32
            }
        },
        state_refresh_needed,
    }
}

impl IntelEngine {
    pub fn get_material_atlas(
        &self,
        vault: &VaultStore,
        request: &MaterialAtlasRequest,
    ) -> SaltResult<MaterialAtlasSummary> {
        if request.material_id.trim().is_empty() || request.source_hash.trim().is_empty() {
            return Err(SaltError::InvalidInput(
                "Material ID and source hash are required for Salt Atlas".into(),
            ));
        }
        let selected_ranges = if request.ranges.is_empty() {
            Vec::new()
        } else {
            normalize_page_ranges(&request.ranges, request.total_pages)?
        };
        let as_of = request.as_of_utc_ms.unwrap_or_else(now_utc_ms);
        let index_pending = self.index_needs_rebuild.load(Ordering::Acquire);
        let conn = self.conn.lock();
        let (cards, mut activity, pending_sync) = load_material_scoped_cards(
            &conn,
            vault,
            &request.material_id,
            &request.source_hash,
            &[],
            request.include_private,
        )?;
        let owner_is_private = vault
            .find_material_view(&request.material_id)
            .ok()
            .flatten()
            .is_some_and(|v| v.page_is_private);
        let exam_metrics = self.material_page_exam_metrics(
            vault,
            &request.material_id,
            &request.source_hash,
            request.include_private || owner_is_private,
        );
        for (pidx, (exam_ids, mistake_ids)) in exam_metrics {
            let entry = activity.entry(pidx).or_default();
            entry.exam_ids.extend(exam_ids);
            entry.open_mistake_ids.extend(mistake_ids);
            entry.exam_count = entry.exam_ids.len() as u32;
            entry.open_mistake_count = entry.open_mistake_ids.len() as u32;
        }
        Ok(aggregate_atlas(
            &request.material_id,
            &request.source_hash,
            request.total_pages,
            &selected_ranges,
            &request.named_ranges,
            as_of,
            &cards,
            &activity,
            index_pending,
            pending_sync,
        ))
    }

    pub fn get_material_atlas_page_detail(
        &self,
        vault: &VaultStore,
        material_id: &str,
        source_hash: &str,
        page_index: u32,
        as_of_utc_ms: Option<i64>,
        include_private: bool,
    ) -> SaltResult<AtlasPageDetail> {
        let as_of = as_of_utc_ms.unwrap_or_else(now_utc_ms);
        let index_pending = self.index_needs_rebuild.load(Ordering::Acquire);
        let range = [PageRange {
            start_page: page_index,
            end_page: page_index,
        }];
        let conn = self.conn.lock();
        let (cards, mut activity, pending_sync) = load_material_scoped_cards(
            &conn,
            vault,
            material_id,
            source_hash,
            &range,
            include_private,
        )?;
        let owner_is_private = vault
            .find_material_view(material_id)
            .ok()
            .flatten()
            .is_some_and(|v| v.page_is_private);
        let exam_metrics = self.material_page_exam_metrics(
            vault,
            material_id,
            source_hash,
            include_private || owner_is_private,
        );
        if let Some((exam_ids, mistake_ids)) = exam_metrics.get(&page_index) {
            let entry = activity.entry(page_index).or_default();
            entry.exam_ids.extend(exam_ids.iter().cloned());
            entry.open_mistake_ids.extend(mistake_ids.iter().cloned());
            entry.exam_count = entry.exam_ids.len() as u32;
            entry.open_mistake_count = entry.open_mistake_ids.len() as u32;
        }
        let card_refs: Vec<&LinkedAtlasCard> = cards.iter().collect();
        let summary = build_page_summary(
            page_index,
            &card_refs,
            activity.get(&page_index),
            as_of,
            index_pending,
            pending_sync,
        );
        let mut detail_cards = Vec::with_capacity(cards.len());
        for card in cards {
            let ref_ids = card
                .refs_by_page
                .get(&page_index)
                .cloned()
                .unwrap_or_default();
            if let Some(fsrs) = card.fsrs {
                let (r_opt, _) = evaluate_card_retrievability(&fsrs, as_of);
                let is_due = fsrs.due_at_utc <= as_of;
                let is_leech = is_leech_card(fsrs.reps, fsrs.lapses, fsrs.difficulty);
                let is_unpracticed = fsrs.last_review_utc.is_none();
                detail_cards.push(AtlasPageCardItem {
                    card_id: card.card_id,
                    page_id: card.page_id,
                    front: card.front,
                    is_due,
                    is_leech,
                    is_unpracticed,
                    retrievability: r_opt.map(|v| v as f32),
                    due_at_utc: fsrs.due_at_utc,
                    reps: fsrs.reps,
                    lapses: fsrs.lapses,
                    state: fsrs.state,
                    ref_ids,
                });
            }
        }
        detail_cards.sort_by(|a, b| {
            b.is_leech
                .cmp(&a.is_leech)
                .then_with(|| b.is_due.cmp(&a.is_due))
                .then_with(|| {
                    a.retrievability
                        .unwrap_or(1.0)
                        .total_cmp(&b.retrievability.unwrap_or(1.0))
                })
                .then_with(|| a.card_id.cmp(&b.card_id))
        });
        Ok(AtlasPageDetail {
            summary,
            cards: detail_cards,
        })
    }

    pub fn list_recall_similar_cards(
        &self,
        vault: &VaultStore,
        material_id: &str,
        source_hash: &str,
        page_ranges: &[PageRange],
        include_private: bool,
    ) -> SaltResult<Vec<salt_types::RecallSimilarCardHint>> {
        let conn = self.conn.lock();
        let (cards, _, _) = load_material_scoped_cards(
            &conn,
            vault,
            material_id,
            source_hash,
            page_ranges,
            include_private,
        )?;
        let mut hints: Vec<salt_types::RecallSimilarCardHint> = cards
            .into_iter()
            .filter_map(|c| {
                let page_index = *c.page_indices.iter().next()?;
                Some(salt_types::RecallSimilarCardHint {
                    card_id: c.card_id,
                    page_id: c.page_id,
                    front: c.front,
                    page_index,
                })
            })
            .collect();
        hints.sort_by(|a, b| {
            a.page_index
                .cmp(&b.page_index)
                .then_with(|| a.card_id.cmp(&b.card_id))
        });
        hints.truncate(50);
        Ok(hints)
    }

    pub(crate) fn select_scoped_material_card_ids(
        &self,
        vault: &VaultStore,
        material_id: &str,
        source_hash: &str,
        page_ranges: &[PageRange],
    ) -> SaltResult<HashMap<String, Vec<String>>> {
        let conn = self.conn.lock();
        let (cards, _, _) = load_material_scoped_cards(
            &conn,
            vault,
            material_id,
            source_hash,
            page_ranges,
            true,
        )?;
        let mut by_card: HashMap<String, Vec<String>> = HashMap::with_capacity(cards.len());
        for card in cards {
            let refs: Vec<String> = card.refs_by_page.into_values().flatten().collect();
            by_card.insert(card.card_id, refs);
        }
        Ok(by_card)
    }
}

pub(crate) fn pick_preferred_source<'a>(
    sources: &'a [salt_types::CardMaterialSourceSummary],
    preferred_refs: Option<&[String]>,
) -> Option<&'a salt_types::CardMaterialSourceSummary> {
    if let Some(pref) = preferred_refs {
        if let Some(found) = sources.iter().find(|s| pref.contains(&s.ref_id)) {
            return Some(found);
        }
    }
    sources.first()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_fsrs(
        card_id: &str,
        page_id: &str,
        due_at_utc: i64,
        last_review_utc: Option<i64>,
        stability: f64,
        difficulty: f64,
        reps: u32,
        lapses: u32,
    ) -> FsrsCardState {
        FsrsCardState {
            card_id: card_id.into(),
            page_id: page_id.into(),
            anchor_halo_id: None,
            front: format!("Front {card_id}"),
            back: format!("Back {card_id}"),
            stability,
            difficulty,
            reps,
            lapses,
            state: if reps == 0 { 0 } else { 2 },
            last_review_utc,
            due_at_utc,
        }
    }

    /// Solve stability `s` so that `compute_retrievability(s, Some(as_of - 1 day), as_of) == target_r`.
    fn stability_for_1d_retrievability(target_r: f64) -> f64 {
        // R = (1 + (19/81) * t / s)^(-0.5) => (1 / R^2 - 1) = (19/81) * t / s => s = (19/81) / (1/R^2 - 1)
        let factor = 19.0 / 81.0;
        factor / (1.0 / (target_r * target_r) - 1.0)
    }

    #[test]
    fn fixed_four_page_sample_matches_section_6_2_specification() {
        let as_of = 1_700_000_000_000i64;
        let one_day = 86_400_000i64;
        let s_60 = stability_for_1d_retrievability(0.60);
        let s_90 = stability_for_1d_retrievability(0.90);

        // Card A cites page 0 (twice!) and page 1: practiced, due, R = 60%
        let card_a = LinkedAtlasCard {
            card_id: "card_a".into(),
            page_id: "page_1".into(),
            front: "Card A".into(),
            fsrs: Some(make_fsrs(
                "card_a",
                "page_1",
                as_of - 1_000,
                Some(as_of - one_day),
                s_60,
                5.0,
                2,
                0,
            )),
            page_indices: BTreeSet::from([0, 1]),
            refs_by_page: BTreeMap::from([
                (0, vec!["ref_a0_1".into(), "ref_a0_2".into()]),
                (1, vec!["ref_a1".into()]),
            ]),
        };
        // Card B cites page 1: practiced, NOT due, R = 90%
        let card_b = LinkedAtlasCard {
            card_id: "card_b".into(),
            page_id: "page_1".into(),
            front: "Card B".into(),
            fsrs: Some(make_fsrs(
                "card_b",
                "page_1",
                as_of + one_day,
                Some(as_of - one_day),
                s_90,
                4.0,
                3,
                0,
            )),
            page_indices: BTreeSet::from([1]),
            refs_by_page: BTreeMap::from([(1, vec!["ref_b1".into()])]),
        };
        // Card C cites page 2: unpracticed (last_review_utc = None) and due
        let card_c = LinkedAtlasCard {
            card_id: "card_c".into(),
            page_id: "page_1".into(),
            front: "Card C".into(),
            fsrs: Some(make_fsrs(
                "card_c",
                "page_1",
                as_of - 500,
                None,
                0.0,
                5.0,
                0,
                0,
            )),
            page_indices: BTreeSet::from([2]),
            refs_by_page: BTreeMap::from([(2, vec!["ref_c2".into()])]),
        };
        // Page 3 has only an annotation
        let activity = BTreeMap::from([(
            3u32,
            PageActivity {
                annotation_count: 1,
                ..Default::default()
            },
        )]);

        let atlas = aggregate_atlas(
            "mat_1",
            "hash_v2",
            Some(4),
            &[PageRange {
                start_page: 0,
                end_page: 1,
            }],
            &[NamedPageRange {
                name: "Reliable Transport".into(),
                ranges: vec![PageRange {
                    start_page: 0,
                    end_page: 1,
                }],
            }],
            as_of,
            &[card_a, card_b, card_c],
            &activity,
            false,
            false,
        );

        // Page 0 (page 1 in 1-based UI): 1 linked card, 1 due, 60%, FocusReview
        let p0 = &atlas.pages[0];
        assert_eq!(p0.linked_card_count, 1);
        assert_eq!(p0.due_card_count, 1);
        assert!((p0.estimated_retrievability.unwrap() - 0.60).abs() < 0.01);
        assert_eq!(p0.status, AtlasStatus::FocusReview);

        // Page 1 (page 2 in 1-based UI): 2 linked cards, 1 due, 75%, FocusReview, explains A at risk
        let p1 = &atlas.pages[1];
        assert_eq!(p1.linked_card_count, 2);
        assert_eq!(p1.due_card_count, 1);
        assert!((p1.estimated_retrievability.unwrap() - 0.75).abs() < 0.01);
        assert_eq!(p1.status, AtlasStatus::FocusReview);
        assert_eq!(p1.risk_card_ids, vec!["card_a"]);

        // Page 2 & 3 (pages 3 & 4 in 1-based UI): both Unassessed
        let p2 = &atlas.pages[2];
        assert_eq!(p2.status, AtlasStatus::Unassessed);
        assert_eq!(p2.unpracticed_card_count, 1);
        assert!(p2.reasons.contains(&AtlasReasonCode::HasUnpracticedCards));

        let p3 = &atlas.pages[3];
        assert_eq!(p3.status, AtlasStatus::Unassessed);
        assert_eq!(p3.linked_card_count, 0);
        assert_eq!(p3.annotation_count, 1);
        assert!(p3.reasons.contains(&AtlasReasonCode::HasAnnotationsOnly));

        // Whole book: 3/4 linked pages, 2/4 assessed pages, 3 distinct cards, 2 due, practiced mean 75%
        assert_eq!(atlas.whole.total_pages, Some(4));
        assert_eq!(atlas.whole.linked_page_count, 3);
        assert_eq!(atlas.whole.assessed_page_count, 2);
        assert_eq!(atlas.whole.distinct_card_count, 3);
        assert_eq!(atlas.whole.due_card_count, 2);
        assert_eq!(atlas.whole.retrievability_sample_count, 2);
        assert!((atlas.whole.estimated_retrievability.unwrap() - 0.75).abs() < 0.01);

        // Named range pages 0..=1: fresh union = 2 distinct cards, 1 due, mean 75%
        let range_m = &atlas.named_ranges[0].metrics;
        assert_eq!(range_m.distinct_card_count, 2);
        assert_eq!(range_m.due_card_count, 1);
        assert!((range_m.estimated_retrievability.unwrap() - 0.75).abs() < 0.01);
    }

    #[test]
    fn real_vault_atlas_and_material_review_scope_filter_and_prioritize_sources() {
        use salt_crdt::{PdfStudyEdit, PdfStudySource};
        use salt_types::{
            new_ulid, ApplyPdfAnnotationRequest, CreateMaterialCitationRequest, FlashCard,
            PageMode, PdfAnchorInput, PdfAnnotationKind, ReviewLog, ReviewRating, ReviewScope,
        };
        let dir = std::env::temp_dir().join(format!("saltnote-atlas-test-{}", new_ulid()));
        std::fs::create_dir_all(&dir).unwrap();
        let vault = VaultStore::open(&dir, Some("atlas-test".into())).unwrap();
        let intel = IntelEngine::open(vault.paths().sqlite_path()).unwrap();

        let owner = vault
            .create_page("Networks", PageMode::Study, false, vec![], "")
            .unwrap();
        let pdf_file = dir.join("net.pdf");
        std::fs::write(&pdf_file, b"%PDF-1.4\n%fake").unwrap();
        let mat = vault
            .add_page_material_local_link(
                &owner.page_id,
                Some("Net".into()),
                "net.pdf",
                "pdf",
                Some("application/pdf".into()),
                13,
                pdf_file.to_str().unwrap(),
                "",
            )
            .unwrap();
        let view = vault.find_material_view(&mat.material_id).unwrap().unwrap();
        let binding = vault.get_local_material_binding(&mat.material_id).unwrap();
        let hash_v2 = "sha_v2_current";
        let hash_v1 = "sha_v1_old";
        let src_v2 = PdfStudySource {
            view: view.clone(),
            source_hash: hash_v2.into(),
            page_count: 4,
            local_binding: binding.clone(),
        };
        let src_v1 = PdfStudySource {
            view,
            source_hash: hash_v1.into(),
            page_count: 4,
            local_binding: binding,
        };

        let make_cit = |src: &PdfStudySource, op: &str, page_index: u32, label: &str| -> String {
            let receipt = vault
                .commit_pdf_study(
                    src,
                    op,
                    Some(page_index),
                    None,
                    PdfStudyEdit::Citation(CreateMaterialCitationRequest {
                        anchor: PdfAnchorInput::Page {
                            page_index,
                            label: Some(label.into()),
                        },
                        custom_label: Some(label.into()),
                    }),
                )
                .unwrap();
            receipt.source_ref_ids[0].clone()
        };

        let r_a0_1 = make_cit(&src_v2, "op_a0_1", 0, "p1-a");
        let r_a0_2 = make_cit(&src_v2, "op_a0_2", 0, "p1-b");
        let r_a1 = make_cit(&src_v2, "op_a1", 1, "p2-a");
        let r_b1 = make_cit(&src_v2, "op_b1", 1, "p2-b");
        let r_c2 = make_cit(&src_v2, "op_c2", 2, "p3-c");
        let r_old0 = make_cit(&src_v1, "op_old0", 0, "old-p1");

        let base_ts = 1_700_000_000_000i64;
        let mk_card = |id: &str, front: &str| {
            let card = FlashCard {
                card_id: id.into(),
                page_id: owner.page_id.clone(),
                anchor_halo_id: None,
                front: front.into(),
                back: format!("Back {front}"),
                created_at_utc: base_ts,
                archived: false,
                card_kind: Default::default(),
                hint_text: None,
                misconception_note: None,
            };
            vault.upsert_card(&card).unwrap();
            card
        };

        let card_a = mk_card("card_a", "Card A");
        vault
            .attach_card_material_sources(
                &owner.page_id,
                &card_a.card_id,
                &[r_a0_1.clone(), r_a0_2.clone(), r_a1.clone()],
            )
            .unwrap();
        let card_b = mk_card("card_b", "Card B");
        vault
            .attach_card_material_sources(&owner.page_id, &card_b.card_id, &[r_b1.clone()])
            .unwrap();
        let card_c = mk_card("card_c", "Card C");
        vault
            .attach_card_material_sources(&owner.page_id, &card_c.card_id, &[r_c2.clone()])
            .unwrap();
        let card_arch = mk_card("card_arch", "Archived");
        vault
            .attach_card_material_sources(&owner.page_id, &card_arch.card_id, &[r_a0_1.clone()])
            .unwrap();
        vault.delete_card(&owner.page_id, &card_arch.card_id).unwrap();
        let card_old = mk_card("card_old", "Old version card");
        vault
            .attach_card_material_sources(&owner.page_id, &card_old.card_id, &[r_old0.clone()])
            .unwrap();

        vault
            .commit_pdf_study(
                &src_v2,
                "op_ann_p3",
                Some(3),
                None,
                PdfStudyEdit::Annotation(ApplyPdfAnnotationRequest::Create {
                    annotation_id: None,
                    anchor: PdfAnchorInput::Page {
                        page_index: 3,
                        label: Some("Page 4 note".into()),
                    },
                    kind: PdfAnnotationKind::StickyNote,
                    color_argb: 0xFF006B58,
                    note_text: "Page 4 note".into(),
                }),
            )
            .unwrap();

        vault
            .append_review_log(
                &owner.page_id,
                &ReviewLog {
                    log_id: format!("log_{}", new_ulid()),
                    card_id: card_a.card_id.clone(),
                    device_id: "dev1".into(),
                    rating: ReviewRating::Again,
                    reviewed_at_utc: base_ts + 10_000,
                    duration_ms: 4_000,
                    operation_id: None,
                },
            )
            .unwrap();
        vault
            .append_review_log(
                &owner.page_id,
                &ReviewLog {
                    log_id: format!("log_{}", new_ulid()),
                    card_id: card_b.card_id.clone(),
                    device_id: "dev1".into(),
                    rating: ReviewRating::Easy,
                    reviewed_at_utc: base_ts + 10_000,
                    duration_ms: 3_000,
                    operation_id: None,
                },
            )
            .unwrap();
        intel.rebuild_from_vault(&vault).unwrap();

        let as_of = base_ts + 2 * 86_400_000;
        let (_, logs_before) = vault.get_all_cards_and_logs();
        let atlas = intel
            .get_material_atlas(
                &vault,
                &MaterialAtlasRequest {
                    material_id: mat.material_id.clone(),
                    source_hash: hash_v2.into(),
                    total_pages: Some(4),
                    ranges: vec![PageRange {
                        start_page: 0,
                        end_page: 1,
                    }],
                    named_ranges: vec![],
                    as_of_utc_ms: Some(as_of),
                    include_private: false,
                },
            )
            .unwrap();
        // Opening Atlas MUST NOT write ReviewLog!
        let (_, logs_after) = vault.get_all_cards_and_logs();
        assert_eq!(logs_before.len(), logs_after.len());

        // Whole book counts: 3 linked pages (0,1,2), 2 assessed pages (0,1), 3 distinct cards (A,B,C)
        assert_eq!(atlas.whole.linked_page_count, 3);
        assert_eq!(atlas.whole.assessed_page_count, 2);
        assert_eq!(atlas.whole.distinct_card_count, 3);
        assert_eq!(atlas.pages[0].linked_card_count, 1);
        assert_eq!(atlas.pages[1].linked_card_count, 2);
        assert_eq!(atlas.pages[2].status, AtlasStatus::Unassessed);
        assert_eq!(atlas.pages[2].unpracticed_card_count, 1);
        assert_eq!(atlas.pages[3].status, AtlasStatus::Unassessed);
        assert_eq!(atlas.pages[3].annotation_count, 1);

        // Material-scoped review for page 1 only should pick ONLY Card A once, prioritizing r_a1!
        let plan = intel
            .build_review_plan_for_scope(
                &vault,
                &ReviewScope::Material {
                    material_id: mat.material_id.clone(),
                    source_hash: hash_v2.into(),
                    page_ranges: vec![PageRange {
                        start_page: 1,
                        end_page: 1,
                    }],
                },
                300,
                2,
                true,
                Some(as_of),
            )
            .unwrap();
        assert_eq!(plan.cards.len(), 1);
        assert_eq!(plan.cards[0].card_id, card_a.card_id);
        assert_eq!(
            plan.cards[0].material_source_ref_id.as_deref(),
            Some(r_a1.as_str())
        );
        assert_eq!(plan.cards[0].material_page_index, Some(1));
        let _ = std::fs::remove_dir_all(&dir);
    }
}
