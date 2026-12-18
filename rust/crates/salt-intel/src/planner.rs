//! Pure deterministic daily & 7-day study planner (Section 3.2 of saltnote_v1.0-RC.md).
use crate::{compute_retrievability, estimate_avg_card_duration_secs, IntelEngine};
use salt_crdt::VaultStore;
use salt_types::{
    sha256_hex, DayPlanPreview, DayWindow, FsrsCardState, GoalBudgetShare, PageRange, PlanEvent,
    PlanEventKind, PlannedTask, PlannedTaskKind, PlannedTaskSource, PlannedTaskStatus, ReviewLog,
    ScopeIssue, StudyGoal, StudyGoalScope, StudyGoalStatus, UnscheduledTaskItem, WeekPlanPreview,
};
use std::collections::{BTreeMap, HashMap, HashSet};

pub const MAX_REVIEW_SEGMENT_CARDS: usize = 30;
pub const MAX_REVIEW_SEGMENT_SECONDS: u32 = 30 * 60;
pub const DEFAULT_MISTAKE_SECONDS: u32 = 120;
pub const DEFAULT_RECALL_SECONDS: u32 = 360;

#[derive(Debug, Clone)]
pub struct PlannerCardCandidate {
    pub card_id: String,
    pub page_id: String,
    pub front: String,
    pub retrievability: f64,
    pub reps: u32,
    pub lapses: u32,
    pub due_at_utc: i64,
    pub last_review_utc: Option<i64>,
    pub goal_ids: Vec<String>,
    pub sources: Vec<PlannedTaskSource>,
    pub is_private: bool,
}

#[derive(Debug, Clone)]
pub struct PlannerMistakeCandidate {
    pub mistake_id: String,
    pub title: String,
    pub estimated_seconds: u32,
    pub due_for_retry_today: bool,
    pub repeat_error_count: u32,
    pub last_attempt_utc: i64,
    pub page_id: Option<String>,
    pub material_id: Option<String>,
    pub source_hash: Option<String>,
    pub goal_ids: Vec<String>,
    pub sources: Vec<PlannedTaskSource>,
    pub is_private: bool,
}

#[derive(Debug, Clone)]
pub struct PlannerRecallCandidate {
    pub candidate_id: String,
    pub kind: PlannedTaskKind, // ActiveRecall or Reading
    pub title: String,
    pub estimated_seconds: u32,
    pub page_id: Option<String>,
    pub material_id: Option<String>,
    pub source_hash: Option<String>,
    pub page_ranges: Vec<PageRange>,
    pub goal_ids: Vec<String>,
    pub sources: Vec<PlannedTaskSource>,
    pub is_private: bool,
}

#[derive(Debug, Clone)]
pub struct PlannerInput {
    pub day_window: DayWindow,
    pub goals: Vec<StudyGoal>,
    pub selected_goal_ids: Vec<String>,
    pub budget_seconds_override: Option<u32>,
    pub avg_card_seconds: u32,
    pub due_cards: Vec<PlannerCardCandidate>,
    pub mistakes: Vec<PlannerMistakeCandidate>,
    pub recall_candidates: Vec<PlannerRecallCandidate>,
    pub events: Vec<PlanEvent>,
    pub scope_issues: Vec<ScopeIssue>,
    pub goal_privacy: HashMap<String, bool>,
}

/// Computes confirmed study seconds on `day_window` by taking the union of overlapping
/// confirmed intervals clipped to `[day_start_utc, day_end_utc)`.
pub fn compute_confirmed_study_seconds(day_window: &DayWindow, events: &[PlanEvent]) -> u32 {
    let mut intervals: Vec<(i64, i64)> = Vec::new();
    let mut seen_fallback_keys: HashSet<String> = HashSet::new();
    let mut fallback_seconds: u64 = 0;

    for ev in events {
        if !matches!(
            ev.kind,
            PlanEventKind::Completed
                | PlanEventKind::Paused
                | PlanEventKind::ManualReadingConfirmed
        ) {
            continue;
        }
        if let (Some(start), Some(end)) = (ev.interval_start_utc, ev.interval_end_utc) {
            if end > start {
                let clipped_start = start.max(day_window.day_start_utc);
                let clipped_end = end.min(day_window.day_end_utc);
                if clipped_end > clipped_start {
                    intervals.push((clipped_start, clipped_end));
                }
            }
        } else if ev.local_date == day_window.local_date && ev.duration_seconds > 0 {
            let dedup_key = ev
                .evidence_id
                .as_deref()
                .filter(|s| !s.is_empty())
                .map(|id| format!("ev:{id}"))
                .unwrap_or_else(|| format!("inst:{}:{}", ev.task_instance_id, ev.event_id));
            if seen_fallback_keys.insert(dedup_key) {
                fallback_seconds = fallback_seconds.saturating_add(ev.duration_seconds as u64);
            }
        }
    }

    intervals.sort_by_key(|&(s, e)| (s, e));
    let mut merged_ms: i64 = 0;
    let mut cur: Option<(i64, i64)> = None;
    for (s, e) in intervals {
        match cur {
            None => cur = Some((s, e)),
            Some((cs, ce)) if s <= ce => cur = Some((cs, ce.max(e))),
            Some((cs, ce)) => {
                merged_ms = merged_ms.saturating_add(ce - cs);
                cur = Some((s, e));
            }
        }
    }
    if let Some((cs, ce)) = cur {
        merged_ms = merged_ms.saturating_add(ce - cs);
    }
    let interval_secs = (merged_ms.max(0) as u64) / 1000;
    let max_day_secs = ((day_window.day_end_utc - day_window.day_start_utc).max(0) as u64) / 1000;
    let total = interval_secs.saturating_add(fallback_seconds);
    if max_day_secs > 0 {
        total.min(max_day_secs) as u32
    } else {
        total.min(u32::MAX as u64) as u32
    }
}

fn parse_ymd_days(ymd: &str) -> Option<i64> {
    if ymd.len() != 10 {
        return None;
    }
    let y: i64 = ymd.get(0..4)?.parse().ok()?;
    let m: i64 = ymd.get(5..7)?.parse().ok()?;
    let d: i64 = ymd.get(8..10)?.parse().ok()?;
    if !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    // Howard Hinnant's days_from_civil algorithm.
    let y = y - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let doy = (153 * (m + if m > 2 { -3 } else { 9 }) + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    Some(era * 146_097 + doe - 719_468)
}

fn days_between(from_ymd: &str, to_ymd: &str) -> Option<i64> {
    Some(parse_ymd_days(to_ymd)? - parse_ymd_days(from_ymd)?)
}

fn scope_fingerprint_for(
    kind: PlannedTaskKind,
    goal_ids: &[String],
    primary_ids: &[String],
) -> String {
    let mut g = goal_ids.to_vec();
    g.sort();
    g.dedup();
    let mut p = primary_ids.to_vec();
    p.sort();
    p.dedup();
    let raw = format!("{}|{}|{}", kind.as_str(), g.join(","), p.join(","));
    sha256_hex(raw.as_bytes())[..16].to_string()
}

fn sort_due_cards(cards: &mut [PlannerCardCandidate]) {
    cards.sort_by(|a, b| {
        let tier = |c: &PlannerCardCandidate| -> u8 {
            if c.reps > 0 && (0.70..=0.90).contains(&c.retrievability) {
                0 // critical rescue
            } else if c.reps > 0 && c.retrievability < 0.50 {
                2 // deep forgotten
            } else {
                1 // standard due / new
            }
        };
        let ta = tier(a);
        let tb = tier(b);
        ta.cmp(&tb)
            .then_with(|| match ta {
                0 => a
                    .retrievability
                    .partial_cmp(&b.retrievability)
                    .unwrap_or(std::cmp::Ordering::Equal),
                2 => b
                    .retrievability
                    .partial_cmp(&a.retrievability)
                    .unwrap_or(std::cmp::Ordering::Equal),
                _ => std::cmp::Ordering::Equal,
            })
            .then_with(|| a.due_at_utc.cmp(&b.due_at_utc))
            .then_with(|| a.card_id.cmp(&b.card_id))
    });
}

fn sort_mistakes(mistakes: &mut [PlannerMistakeCandidate]) {
    mistakes.sort_by(|a, b| {
        b.due_for_retry_today
            .cmp(&a.due_for_retry_today)
            .then_with(|| b.repeat_error_count.cmp(&a.repeat_error_count))
            .then_with(|| a.last_attempt_utc.cmp(&b.last_attempt_utc))
            .then_with(|| a.mistake_id.cmp(&b.mistake_id))
    });
}

/// Pure, side-effect-free daily study planner implementing Section 3.2.
pub fn compute_day_plan(input: &PlannerInput) -> DayPlanPreview {
    let day = &input.day_window;
    let avg_card_secs = input.avg_card_seconds.clamp(5, 90);
    let selected_set: HashSet<&str> = input.selected_goal_ids.iter().map(String::as_str).collect();

    // Filter active goals eligible on this day window.
    let mut active_goals: Vec<&StudyGoal> = input
        .goals
        .iter()
        .filter(|g| {
            g.status == StudyGoalStatus::Active
                && (selected_set.is_empty() || selected_set.contains(g.goal_id.as_str()))
                && g.start_date.as_str() <= day.local_date.as_str()
                && g.active_weekdays.contains(&day.weekday)
        })
        .collect();

    // Sort active goals by priority desc, nearest target_date asc (None last), goal_id asc.
    active_goals.sort_by(|a, b| {
        b.policy
            .priority
            .cmp(&a.policy.priority)
            .then_with(|| match (&a.target_date, &b.target_date) {
                (Some(da), Some(db)) => da.cmp(db),
                (Some(_), None) => std::cmp::Ordering::Less,
                (None, Some(_)) => std::cmp::Ordering::Greater,
                (None, None) => std::cmp::Ordering::Equal,
            })
            .then_with(|| a.goal_id.cmp(&b.goal_id))
    });

    let active_goal_ids: HashSet<&str> = active_goals.iter().map(|g| g.goal_id.as_str()).collect();
    let sum_caps: u32 = active_goals
        .iter()
        .map(|g| (g.daily_minutes as u32).saturating_mul(60))
        .fold(0u32, |acc, v| acc.saturating_add(v));

    let total_budget_seconds: u32 = match input.budget_seconds_override {
        Some(override_secs) => override_secs,
        None => active_goals
            .iter()
            .map(|g| (g.daily_minutes as u32).saturating_mul(60))
            .max()
            .unwrap_or(0),
    };

    // Allocate goal budget shares (respecting caps and total shared budget, round-robin on ties).
    let goal_budget_shares = compute_goal_budget_shares(
        &active_goals,
        total_budget_seconds.min(if input.budget_seconds_override.is_some() {
            total_budget_seconds
        } else {
            sum_caps
        }),
        &day.local_date,
        &input.goal_privacy,
    );

    // Step 1: Deduct confirmed study time on this day (union of intervals).
    let completed_seconds = compute_confirmed_study_seconds(day, &input.events);

    // Inspect today's events for completed / skipped / deferred / in-progress states.
    let mut completed_task_keys: HashSet<String> = HashSet::new();
    let mut skipped_task_keys: HashSet<String> = HashSet::new();
    let mut deferred_task_keys: HashSet<String> = HashSet::new();
    let mut completed_card_ids: HashSet<String> = HashSet::new();
    let mut completed_mistake_ids: HashSet<String> = HashSet::new();
    let mut active_instances: BTreeMap<String, &PlanEvent> = BTreeMap::new();
    let mut finished_instances: HashSet<String> = HashSet::new();

    for ev in &input.events {
        if ev.local_date == day.local_date {
            match ev.kind {
                PlanEventKind::Completed | PlanEventKind::ManualReadingConfirmed => {
                    if !ev.task_key.is_empty() {
                        completed_task_keys.insert(ev.task_key.clone());
                    }
                    finished_instances.insert(ev.task_instance_id.clone());
                    for c in &ev.frozen_card_ids {
                        completed_card_ids.insert(c.clone());
                    }
                    for m in &ev.frozen_mistake_ids {
                        completed_mistake_ids.insert(m.clone());
                    }
                }
                PlanEventKind::Skipped => {
                    if !ev.task_key.is_empty() {
                        skipped_task_keys.insert(ev.task_key.clone());
                    }
                    finished_instances.insert(ev.task_instance_id.clone());
                }
                PlanEventKind::Started | PlanEventKind::Resumed | PlanEventKind::Paused => {
                    active_instances.insert(ev.task_instance_id.clone(), ev);
                }
                PlanEventKind::Deferred | PlanEventKind::PinnedExam => {}
            }
        }
        if ev.kind == PlanEventKind::Deferred {
            if let Some(until) = ev.defer_until_date.as_deref() {
                if until > day.local_date.as_str() && !ev.task_key.is_empty() {
                    deferred_task_keys.insert(ev.task_key.clone());
                }
            } else if ev.local_date == day.local_date && !ev.task_key.is_empty() {
                deferred_task_keys.insert(ev.task_key.clone());
            }
        }
    }
    active_instances.retain(|id, _| !finished_instances.contains(id));

    let mut tasks: Vec<PlannedTask> = Vec::new();
    let mut deferred_items: Vec<UnscheduledTaskItem> = Vec::new();
    let mut reserved_exam_seconds: u32 = 0;

    // Preserve user-pinned exams scheduled for today.
    let available_after_completed = total_budget_seconds.saturating_sub(completed_seconds);
    for goal in &active_goals {
        let goal_private = *input.goal_privacy.get(&goal.goal_id).unwrap_or(&false);
        for slot in &goal.exam_schedule {
            if !slot.pinned || slot.local_date != day.local_date {
                continue;
            }
            let slot_secs = (slot.duration_minutes as u32).saturating_mul(60);
            let fp = scope_fingerprint_for(
                PlannedTaskKind::PinnedExam,
                std::slice::from_ref(&goal.goal_id),
                std::slice::from_ref(&slot.slot_id),
            );
            let task_key = format!("{}:pinned_exam:{fp}:0", day.local_date);
            if completed_task_keys.contains(&task_key)
                || skipped_task_keys.contains(&task_key)
                || deferred_task_keys.contains(&task_key)
            {
                continue;
            }
            if reserved_exam_seconds.saturating_add(slot_secs) <= available_after_completed {
                reserved_exam_seconds = reserved_exam_seconds.saturating_add(slot_secs);
                tasks.push(PlannedTask {
                    task_key,
                    task_instance_id: None,
                    kind: PlannedTaskKind::PinnedExam,
                    status: PlannedTaskStatus::Pending,
                    goal_ids: vec![goal.goal_id.clone()],
                    segment_index: 0,
                    estimated_seconds: slot_secs,
                    card_ids: Vec::new(),
                    mistake_ids: Vec::new(),
                    material_id: None,
                    source_hash: None,
                    page_ranges: Vec::new(),
                    page_id: None,
                    exam_slot_id: Some(slot.slot_id.clone()),
                    title: if goal_private {
                        "Private study exam".into()
                    } else {
                        slot.title.clone()
                    },
                    reason: format!("Pinned exam ({} min)", slot.duration_minutes),
                    sources: vec![PlannedTaskSource {
                        goal_id: goal.goal_id.clone(),
                        scope_kind: "exam_schedule".into(),
                        object_id: slot.slot_id.clone(),
                        label: if goal_private {
                            "Private".into()
                        } else {
                            slot.title.clone()
                        },
                        is_private: goal_private,
                    }],
                    is_private: goal_private,
                    scope_fingerprint: fp,
                });
            } else {
                deferred_items.push(UnscheduledTaskItem {
                    kind: PlannedTaskKind::PinnedExam,
                    goal_ids: vec![goal.goal_id.clone()],
                    item_count: 1,
                    estimated_seconds: slot_secs,
                    reason_code: "exam_exceeds_remaining_budget".into(),
                    reason: format!(
                        "Exam requires {} min but only {} min remain today",
                        slot.duration_minutes,
                        available_after_completed.saturating_sub(reserved_exam_seconds) / 60
                    ),
                    suggested_actions: vec![
                        "reschedule".into(),
                        "shorten_exam".into(),
                        "add_time_today".into(),
                    ],
                });
            }
        }
    }

    let remaining_budget_seconds =
        available_after_completed.saturating_sub(reserved_exam_seconds);

    // Step 2: Filter & deduplicate candidates belonging to active goals.
    let mut due_by_id: BTreeMap<String, PlannerCardCandidate> = BTreeMap::new();
    for card in &input.due_cards {
        if completed_card_ids.contains(&card.card_id) {
            continue;
        }
        // Only cards due at or before now_utc (if already reviewed today and due in future, skip).
        if card.due_at_utc > day.now_utc {
            continue;
        }
        let matching_goals: Vec<String> = card
            .goal_ids
            .iter()
            .filter(|gid| active_goal_ids.contains(gid.as_str()))
            .cloned()
            .collect();
        if matching_goals.is_empty() && !active_goals.is_empty() {
            continue;
        }
        due_by_id
            .entry(card.card_id.clone())
            .and_modify(|existing| {
                for g in &matching_goals {
                    if !existing.goal_ids.contains(g) {
                        existing.goal_ids.push(g.clone());
                    }
                }
                existing.is_private |= card.is_private;
                for s in &card.sources {
                    if !existing.sources.contains(s) {
                        existing.sources.push(s.clone());
                    }
                }
            })
            .or_insert_with(|| {
                let mut cloned = card.clone();
                cloned.goal_ids = matching_goals;
                cloned
            });
    }
    let mut due_cards: Vec<PlannerCardCandidate> = due_by_id.into_values().collect();
    sort_due_cards(&mut due_cards);

    let mut mistake_by_id: BTreeMap<String, PlannerMistakeCandidate> = BTreeMap::new();
    for m in &input.mistakes {
        if completed_mistake_ids.contains(&m.mistake_id) {
            continue;
        }
        let matching_goals: Vec<String> = m
            .goal_ids
            .iter()
            .filter(|gid| active_goal_ids.contains(gid.as_str()))
            .cloned()
            .collect();
        if matching_goals.is_empty() && !active_goals.is_empty() {
            continue;
        }
        mistake_by_id
            .entry(m.mistake_id.clone())
            .and_modify(|existing| {
                for g in &matching_goals {
                    if !existing.goal_ids.contains(g) {
                        existing.goal_ids.push(g.clone());
                    }
                }
                existing.is_private |= m.is_private;
            })
            .or_insert_with(|| {
                let mut cloned = m.clone();
                cloned.goal_ids = matching_goals;
                cloned
            });
    }
    let mut mistakes: Vec<PlannerMistakeCandidate> = mistake_by_id.into_values().collect();
    sort_mistakes(&mut mistakes);

    let mut recall_candidates: Vec<PlannerRecallCandidate> = input
        .recall_candidates
        .iter()
        .filter(|r| {
            active_goals.is_empty()
                || r.goal_ids
                    .iter()
                    .any(|gid| active_goal_ids.contains(gid.as_str()))
        })
        .cloned()
        .collect();
    recall_candidates.sort_by(|a, b| a.candidate_id.cmp(&b.candidate_id));

    // Step 3: Allocate remaining_budget_seconds -> 50% due, 30% mistakes, 20% recall (remainder on last).
    let init_due = remaining_budget_seconds.saturating_mul(50) / 100;
    let init_mistake = remaining_budget_seconds.saturating_mul(30) / 100;
    let init_recall = remaining_budget_seconds
        .saturating_sub(init_due)
        .saturating_sub(init_mistake);

    let due_demand = (due_cards.len() as u32).saturating_mul(avg_card_secs);
    let mistake_demand: u32 = mistakes
        .iter()
        .map(|m| m.estimated_seconds.max(30))
        .fold(0u32, |a, b| a.saturating_add(b));
    let recall_demand: u32 = recall_candidates
        .iter()
        .map(|r| r.estimated_seconds.max(60))
        .fold(0u32, |a, b| a.saturating_add(b));

    let mut due_alloc = init_due.min(due_demand);
    let mut mistake_alloc = init_mistake.min(mistake_demand);
    let mut recall_alloc = init_recall.min(recall_demand);

    let mut surplus = remaining_budget_seconds
        .saturating_sub(due_alloc)
        .saturating_sub(mistake_alloc)
        .saturating_sub(recall_alloc);

    // Overflow order: due cards -> mistakes -> recall/reading.
    if surplus > 0 && due_demand > due_alloc {
        let extra = surplus.min(due_demand - due_alloc);
        due_alloc += extra;
        surplus -= extra;
    }
    if surplus > 0 && mistake_demand > mistake_alloc {
        let extra = surplus.min(mistake_demand - mistake_alloc);
        mistake_alloc += extra;
        surplus -= extra;
    }
    if surplus > 0 && recall_demand > recall_alloc {
        let extra = surplus.min(recall_demand - recall_alloc);
        recall_alloc += extra;
        let _ = surplus - extra;
    }

    // Build due review segments (max 30 cards AND max 30 min per segment; planner allows <5 cards!).
    let fit_cards = (due_alloc / avg_card_secs.max(1)) as usize;
    let scheduled_due_count = fit_cards.min(due_cards.len());
    let max_cards_per_seg =
        ((MAX_REVIEW_SEGMENT_SECONDS / avg_card_secs.max(1)) as usize).clamp(1, MAX_REVIEW_SEGMENT_CARDS);

    if scheduled_due_count > 0 {
        let mut offset = 0usize;
        let mut seg_idx = 0u32;
        while offset < scheduled_due_count {
            let end = (offset + max_cards_per_seg).min(scheduled_due_count);
            let slice = &due_cards[offset..end];
            let card_ids: Vec<String> = slice.iter().map(|c| c.card_id.clone()).collect();
            let mut goal_ids: Vec<String> = slice
                .iter()
                .flat_map(|c| c.goal_ids.iter().cloned())
                .collect();
            goal_ids.sort();
            goal_ids.dedup();
            let is_private = slice.iter().any(|c| c.is_private);
            let leech_or_lapsed = slice.iter().filter(|c| c.lapses >= 2).count();
            let est_secs = (slice.len() as u32).saturating_mul(avg_card_secs);
            let fp = scope_fingerprint_for(PlannedTaskKind::DueReview, &goal_ids, &card_ids);
            let task_key = format!("{}:due_review:{fp}:{seg_idx}", day.local_date);

            if !completed_task_keys.contains(&task_key)
                && !skipped_task_keys.contains(&task_key)
                && !deferred_task_keys.contains(&task_key)
            {
                let in_prog = active_instances
                    .values()
                    .find(|ev| ev.task_key == task_key)
                    .map(|ev| ev.task_instance_id.clone());
                let reason = if leech_or_lapsed > 0 {
                    format!(
                        "{} repeatedly missed, {} due today",
                        leech_or_lapsed,
                        slice.len()
                    )
                } else {
                    format!("{} due cards today", slice.len())
                };
                tasks.push(PlannedTask {
                    task_key,
                    task_instance_id: in_prog.clone(),
                    kind: PlannedTaskKind::DueReview,
                    status: if in_prog.is_some() {
                        PlannedTaskStatus::InProgress
                    } else {
                        PlannedTaskStatus::Pending
                    },
                    goal_ids,
                    segment_index: seg_idx,
                    estimated_seconds: est_secs,
                    card_ids,
                    mistake_ids: Vec::new(),
                    material_id: None,
                    source_hash: None,
                    page_ranges: Vec::new(),
                    page_id: slice.first().map(|c| c.page_id.clone()),
                    exam_slot_id: None,
                    title: if is_private {
                        format!("Private due review ({} cards)", slice.len())
                    } else {
                        format!("Review due cards ({} cards)", slice.len())
                    },
                    reason,
                    sources: slice
                        .iter()
                        .flat_map(|c| c.sources.iter().cloned())
                        .take(5)
                        .collect(),
                    is_private,
                    scope_fingerprint: fp,
                });
            }
            offset = end;
            seg_idx += 1;
        }
    }

    if due_cards.len() > scheduled_due_count {
        let leftover = (due_cards.len() - scheduled_due_count) as u32;
        let mut goal_ids: Vec<String> = due_cards[scheduled_due_count..]
            .iter()
            .flat_map(|c| c.goal_ids.iter().cloned())
            .collect();
        goal_ids.sort();
        goal_ids.dedup();
        deferred_items.push(UnscheduledTaskItem {
            kind: PlannedTaskKind::DueReview,
            goal_ids,
            item_count: leftover,
            estimated_seconds: leftover.saturating_mul(avg_card_secs),
            reason_code: if scheduled_due_count == 0 {
                "single_card_exceeds_budget".into()
            } else {
                "budget_exceeded".into()
            },
            reason: format!("{leftover} due cards left for later"),
            suggested_actions: vec!["add_time_today".into(), "defer_to_tomorrow".into()],
        });
    }

    // Build mistake retry tasks within `mistake_alloc`.
    let mut chosen_mistakes: Vec<&PlannerMistakeCandidate> = Vec::new();
    let mut mistake_secs_used: u32 = 0;
    for m in &mistakes {
        let est = m.estimated_seconds.max(30);
        if mistake_secs_used.saturating_add(est) <= mistake_alloc {
            mistake_secs_used = mistake_secs_used.saturating_add(est);
            chosen_mistakes.push(m);
        }
    }
    if !chosen_mistakes.is_empty() {
        let mistake_ids: Vec<String> = chosen_mistakes
            .iter()
            .map(|m| m.mistake_id.clone())
            .collect();
        let mut goal_ids: Vec<String> = chosen_mistakes
            .iter()
            .flat_map(|m| m.goal_ids.iter().cloned())
            .collect();
        goal_ids.sort();
        goal_ids.dedup();
        let is_private = chosen_mistakes.iter().any(|m| m.is_private);
        let due_today_cnt = chosen_mistakes
            .iter()
            .filter(|m| m.due_for_retry_today)
            .count();
        let fp = scope_fingerprint_for(PlannedTaskKind::MistakeRetry, &goal_ids, &mistake_ids);
        let task_key = format!("{}:mistake_retry:{fp}:0", day.local_date);
        if !completed_task_keys.contains(&task_key)
            && !skipped_task_keys.contains(&task_key)
            && !deferred_task_keys.contains(&task_key)
        {
            let in_prog = active_instances
                .values()
                .find(|ev| ev.task_key == task_key)
                .map(|ev| ev.task_instance_id.clone());
            tasks.push(PlannedTask {
                task_key,
                task_instance_id: in_prog.clone(),
                kind: PlannedTaskKind::MistakeRetry,
                status: if in_prog.is_some() {
                    PlannedTaskStatus::InProgress
                } else {
                    PlannedTaskStatus::Pending
                },
                goal_ids,
                segment_index: 0,
                estimated_seconds: mistake_secs_used,
                card_ids: Vec::new(),
                mistake_ids,
                material_id: chosen_mistakes.first().and_then(|m| m.material_id.clone()),
                source_hash: chosen_mistakes.first().and_then(|m| m.source_hash.clone()),
                page_ranges: Vec::new(),
                page_id: chosen_mistakes.first().and_then(|m| m.page_id.clone()),
                exam_slot_id: None,
                title: if is_private {
                    format!("Private mistake retry ({} items)", chosen_mistakes.len())
                } else {
                    format!("Retry mistakes ({} items)", chosen_mistakes.len())
                },
                reason: format!(
                    "{} due for retry ({} scheduled)",
                    due_today_cnt,
                    chosen_mistakes.len()
                ),
                sources: chosen_mistakes
                    .iter()
                    .flat_map(|m| m.sources.iter().cloned())
                    .take(5)
                    .collect(),
                is_private,
                scope_fingerprint: fp,
            });
        }
    }
    if mistakes.len() > chosen_mistakes.len() {
        let leftover = (mistakes.len() - chosen_mistakes.len()) as u32;
        let rem_secs: u32 = mistakes[chosen_mistakes.len()..]
            .iter()
            .map(|m| m.estimated_seconds.max(30))
            .fold(0u32, |a, b| a.saturating_add(b));
        deferred_items.push(UnscheduledTaskItem {
            kind: PlannedTaskKind::MistakeRetry,
            goal_ids: active_goals.iter().map(|g| g.goal_id.clone()).collect(),
            item_count: leftover,
            estimated_seconds: rem_secs,
            reason_code: "budget_exceeded".into(),
            reason: format!("{leftover} mistakes left for later"),
            suggested_actions: vec!["add_time_today".into(), "defer_to_tomorrow".into()],
        });
    }

    // Build active recall / reading tasks within `recall_alloc`.
    let mut recall_secs_used: u32 = 0;
    let mut scheduled_recalls = 0usize;
    for (idx, cand) in recall_candidates.iter().enumerate() {
        let est = cand.estimated_seconds.max(60);
        if recall_secs_used.saturating_add(est) > recall_alloc {
            continue;
        }
        recall_secs_used = recall_secs_used.saturating_add(est);
        scheduled_recalls += 1;
        let fp = scope_fingerprint_for(
            cand.kind,
            &cand.goal_ids,
            std::slice::from_ref(&cand.candidate_id),
        );
        let task_key = format!("{}:{}:{fp}:{idx}", day.local_date, cand.kind.as_str());
        if completed_task_keys.contains(&task_key)
            || skipped_task_keys.contains(&task_key)
            || deferred_task_keys.contains(&task_key)
        {
            continue;
        }
        let in_prog = active_instances
            .values()
            .find(|ev| ev.task_key == task_key)
            .map(|ev| ev.task_instance_id.clone());
        tasks.push(PlannedTask {
            task_key,
            task_instance_id: in_prog.clone(),
            kind: cand.kind,
            status: if in_prog.is_some() {
                PlannedTaskStatus::InProgress
            } else {
                PlannedTaskStatus::Pending
            },
            goal_ids: cand.goal_ids.clone(),
            segment_index: idx as u32,
            estimated_seconds: est,
            card_ids: Vec::new(),
            mistake_ids: Vec::new(),
            material_id: cand.material_id.clone(),
            source_hash: cand.source_hash.clone(),
            page_ranges: cand.page_ranges.clone(),
            page_id: cand.page_id.clone(),
            exam_slot_id: None,
            title: if cand.is_private {
                "Private active recall".into()
            } else {
                cand.title.clone()
            },
            reason: if cand.kind == PlannedTaskKind::Reading {
                "Unassessed material pages for reading".into()
            } else {
                "Active recall on uncovered scope".into()
            },
            sources: cand.sources.clone(),
            is_private: cand.is_private,
            scope_fingerprint: fp,
        });
    }
    if recall_candidates.len() > scheduled_recalls {
        let leftover = (recall_candidates.len() - scheduled_recalls) as u32;
        deferred_items.push(UnscheduledTaskItem {
            kind: PlannedTaskKind::ActiveRecall,
            goal_ids: active_goals.iter().map(|g| g.goal_id.clone()).collect(),
            item_count: leftover,
            estimated_seconds: leftover.saturating_mul(DEFAULT_RECALL_SECONDS),
            reason_code: "budget_exceeded".into(),
            reason: format!("{leftover} recall/reading sessions left for later"),
            suggested_actions: vec!["add_time_today".into(), "defer_to_tomorrow".into()],
        });
    }

    // Order tasks: InProgress first, then DueReview, MistakeRetry, ActiveRecall/Reading, PinnedExam.
    tasks.sort_by(|a, b| {
        let in_prog_rank = |t: &PlannedTask| if t.status == PlannedTaskStatus::InProgress { 0 } else { 1 };
        let kind_rank = |k: PlannedTaskKind| match k {
            PlannedTaskKind::DueReview => 0,
            PlannedTaskKind::MistakeRetry => 1,
            PlannedTaskKind::ActiveRecall => 2,
            PlannedTaskKind::Reading => 3,
            PlannedTaskKind::PinnedExam => 4,
        };
        in_prog_rank(a)
            .cmp(&in_prog_rank(b))
            .then_with(|| kind_rank(a.kind).cmp(&kind_rank(b.kind)))
            .then_with(|| a.segment_index.cmp(&b.segment_index))
            .then_with(|| a.task_key.cmp(&b.task_key))
    });

    // Deadline / backlog notice (never inflates FSRS or promises mastery).
    let backlog_warning = build_backlog_warning(&active_goals, &day.local_date, &deferred_items);

    let mut preview = DayPlanPreview {
        plan_fingerprint: String::new(),
        local_date: day.local_date.clone(),
        zone_id: day.zone_id.clone(),
        total_budget_seconds,
        completed_seconds,
        reserved_exam_seconds,
        remaining_budget_seconds,
        due_bucket_seconds: due_alloc,
        mistake_bucket_seconds: mistake_alloc,
        recall_bucket_seconds: recall_alloc,
        avg_card_seconds: avg_card_secs,
        tasks,
        deferred_items,
        scope_issues: input.scope_issues.clone(),
        goal_budget_shares,
        backlog_warning,
    };
    let canonical = serde_json::to_vec(&preview).unwrap_or_default();
    preview.plan_fingerprint = sha256_hex(&canonical)[..24].to_string();
    preview
}

fn compute_goal_budget_shares(
    active_goals: &[&StudyGoal],
    shared_budget: u32,
    local_date: &str,
    goal_privacy: &HashMap<String, bool>,
) -> Vec<GoalBudgetShare> {
    if active_goals.is_empty() {
        return Vec::new();
    }
    let mut shares: Vec<GoalBudgetShare> = active_goals
        .iter()
        .map(|g| {
            let is_private = *goal_privacy.get(&g.goal_id).unwrap_or(&false);
            GoalBudgetShare {
                goal_id: g.goal_id.clone(),
                title: if is_private {
                    "Private study goal".into()
                } else {
                    g.title.clone()
                },
                allocated_seconds: 0,
                cap_seconds: (g.daily_minutes as u32).saturating_mul(60),
                days_remaining: g
                    .target_date
                    .as_deref()
                    .and_then(|d| days_between(local_date, d)),
                is_private,
            }
        })
        .collect();

    // Group by (priority, target_date) in sorted order; distribute round-robin within each tie group.
    let mut remaining = shared_budget;
    let mut idx = 0usize;
    while idx < active_goals.len() && remaining > 0 {
        let prio = active_goals[idx].policy.priority;
        let target = &active_goals[idx].target_date;
        let mut end = idx + 1;
        while end < active_goals.len()
            && active_goals[end].policy.priority == prio
            && &active_goals[end].target_date == target
        {
            end += 1;
        }
        // Round-robin water-filling across indices [idx..end) up to each goal's cap_seconds.
        let mut active_indices: Vec<usize> = (idx..end)
            .filter(|&i| shares[i].allocated_seconds < shares[i].cap_seconds)
            .collect();
        while remaining > 0 && !active_indices.is_empty() {
            let n = active_indices.len() as u32;
            let chunk = (remaining / n).max(1);
            let mut progressed = false;
            for &i in &active_indices {
                if remaining == 0 {
                    break;
                }
                let room = shares[i].cap_seconds - shares[i].allocated_seconds;
                let give = room.min(chunk).min(remaining);
                if give > 0 {
                    shares[i].allocated_seconds += give;
                    remaining -= give;
                    progressed = true;
                }
            }
            if !progressed {
                break;
            }
            active_indices.retain(|&i| shares[i].allocated_seconds < shares[i].cap_seconds);
        }
        idx = end;
    }
    shares
}

fn build_backlog_warning(
    active_goals: &[&StudyGoal],
    local_date: &str,
    deferred: &[UnscheduledTaskItem],
) -> Option<String> {
    let overdue = active_goals.iter().any(|g| {
        g.target_date
            .as_deref()
            .is_some_and(|d| d < local_date)
    });
    if overdue {
        return Some("A study goal has passed its target date; extend, complete, or archive it.".into());
    }
    if deferred.is_empty() {
        return None;
    }
    let total_deferred: u32 = deferred.iter().map(|d| d.item_count).sum();
    let near_deadline = active_goals.iter().any(|g| {
        g.target_date
            .as_deref()
            .and_then(|d| days_between(local_date, d))
            .is_some_and(|days| days <= 3)
    });
    if near_deadline {
        Some(format!(
            "Target date is approaching with {total_deferred} unscheduled items remaining today."
        ))
    } else {
        Some(format!(
            "{total_deferred} items exceed today's budget and remain unscheduled."
        ))
    }
}

impl IntelEngine {
    /// Builds a read-only daily plan preview directly from Vault + Intel state without writing anything.
    pub fn preview_day_plan(
        &self,
        vault: &VaultStore,
        selected_goal_ids: &[String],
        day_window: &DayWindow,
        budget_seconds_override: Option<u32>,
        mistakes: Vec<PlannerMistakeCandidate>,
    ) -> salt_types::SaltResult<DayPlanPreview> {
        let goals = vault.list_study_goals();
        let events = vault.list_plan_events(None);
        let (_, all_logs) = vault.get_all_cards_and_logs();
        let avg_card_seconds = estimate_avg_card_duration_secs(&all_logs);

        let all_pages = vault.list_pages();
        let page_map: HashMap<String, _> = all_pages
            .iter()
            .map(|p| (p.meta.page_id.clone(), p))
            .collect();
        let all_due: Vec<FsrsCardState> = self.list_due_cards(Some(day_window.now_utc))?;
        let due_by_page: HashMap<String, Vec<&FsrsCardState>> = {
            let mut m: HashMap<String, Vec<&FsrsCardState>> = HashMap::new();
            for c in &all_due {
                m.entry(c.page_id.clone()).or_default().push(c);
            }
            m
        };
        let due_by_id: HashMap<&str, &FsrsCardState> = all_due
            .iter()
            .map(|c| (c.card_id.as_str(), c))
            .collect();

        let mut scope_issues = Vec::new();
        let mut goal_privacy: HashMap<String, bool> = HashMap::new();
        let mut card_candidates: Vec<PlannerCardCandidate> = Vec::new();
        let mut recall_candidates: Vec<PlannerRecallCandidate> = Vec::new();

        for goal in &goals {
            if goal.status != StudyGoalStatus::Active {
                continue;
            }
            if !selected_goal_ids.is_empty() && !selected_goal_ids.contains(&goal.goal_id) {
                continue;
            }
            let mut goal_is_private = false;
            for scope in &goal.scopes {
                match scope {
                    StudyGoalScope::Page { page_id } => {
                        let Some(page) = page_map.get(page_id) else {
                            scope_issues.push(ScopeIssue {
                                goal_id: goal.goal_id.clone(),
                                scope_kind: "page".into(),
                                object_id: page_id.clone(),
                                code: "page_missing".into(),
                                message: "Target page was deleted or is unavailable".into(),
                            });
                            continue;
                        };
                        goal_is_private |= page.meta.is_private;
                        let page_cards = due_by_page.get(page_id).map(Vec::as_slice).unwrap_or(&[]);
                        for c in page_cards {
                            card_candidates.push(card_to_candidate(
                                c,
                                day_window.now_utc,
                                &goal.goal_id,
                                PlannedTaskSource {
                                    goal_id: goal.goal_id.clone(),
                                    scope_kind: "page".into(),
                                    object_id: page_id.clone(),
                                    label: if page.meta.is_private {
                                        "Private page".into()
                                    } else {
                                        page.meta.title.clone()
                                    },
                                    is_private: page.meta.is_private,
                                },
                                page.meta.is_private,
                            ));
                        }
                        if page_cards.is_empty() {
                            recall_candidates.push(PlannerRecallCandidate {
                                candidate_id: format!("page:{page_id}"),
                                kind: PlannedTaskKind::ActiveRecall,
                                title: if page.meta.is_private {
                                    "Private page recall".into()
                                } else {
                                    format!("Recall: {}", page.meta.title)
                                },
                                estimated_seconds: DEFAULT_RECALL_SECONDS,
                                page_id: Some(page_id.clone()),
                                material_id: None,
                                source_hash: None,
                                page_ranges: Vec::new(),
                                goal_ids: vec![goal.goal_id.clone()],
                                sources: vec![PlannedTaskSource {
                                    goal_id: goal.goal_id.clone(),
                                    scope_kind: "page".into(),
                                    object_id: page_id.clone(),
                                    label: if page.meta.is_private {
                                        "Private".into()
                                    } else {
                                        page.meta.title.clone()
                                    },
                                    is_private: page.meta.is_private,
                                }],
                                is_private: page.meta.is_private,
                            });
                        }
                    }
                    StudyGoalScope::Tag { tag } => {
                        let norm = tag.trim().trim_start_matches('#').to_lowercase();
                        let matched_pages: Vec<_> = all_pages
                            .iter()
                            .filter(|p| {
                                p.meta
                                    .tags
                                    .iter()
                                    .any(|t| t.trim().trim_start_matches('#').to_lowercase() == norm)
                            })
                            .collect();
                        for page in matched_pages {
                            goal_is_private |= page.meta.is_private;
                            for c in due_by_page
                                .get(&page.meta.page_id)
                                .map(Vec::as_slice)
                                .unwrap_or(&[])
                            {
                                card_candidates.push(card_to_candidate(
                                    c,
                                    day_window.now_utc,
                                    &goal.goal_id,
                                    PlannedTaskSource {
                                        goal_id: goal.goal_id.clone(),
                                        scope_kind: "tag".into(),
                                        object_id: tag.clone(),
                                        label: format!("#{tag}"),
                                        is_private: page.meta.is_private,
                                    },
                                    page.meta.is_private,
                                ));
                            }
                        }
                    }
                    StudyGoalScope::Material {
                        material_id,
                        source_hash,
                        ranges,
                    } => {
                        let found = vault
                            .list_all_materials()
                            .into_iter()
                            .find(|m| m.material.material_id == *material_id);
                        let Some(mat_view) = found else {
                            scope_issues.push(ScopeIssue {
                                goal_id: goal.goal_id.clone(),
                                scope_kind: "material".into(),
                                object_id: material_id.clone(),
                                code: "material_missing".into(),
                                message: "Referenced material was deleted or not synced yet".into(),
                            });
                            continue;
                        };
                        let owner_private = page_map
                            .get(&mat_view.material.page_id)
                            .is_some_and(|p| p.meta.is_private);
                        goal_is_private |= owner_private;
                        let current_hash = mat_view.material.asset_hash.as_deref().unwrap_or("");
                        if !current_hash.is_empty() && current_hash != source_hash.as_str() {
                            scope_issues.push(ScopeIssue {
                                goal_id: goal.goal_id.clone(),
                                scope_kind: "material".into(),
                                object_id: material_id.clone(),
                                code: "source_changed".into(),
                                message: "Material file version changed; re-select page ranges before scheduling".into(),
                            });
                            continue;
                        }
                        if let Ok(scoped_cards) = self.select_scoped_material_card_ids(
                            vault,
                            material_id,
                            source_hash,
                            ranges,
                        ) {
                            for cid in scoped_cards.keys() {
                                if let Some(card_state) = due_by_id.get(cid.as_str()) {
                                    let c_priv = owner_private
                                        || page_map
                                            .get(&card_state.page_id)
                                            .is_some_and(|p| p.meta.is_private);
                                    goal_is_private |= c_priv;
                                    card_candidates.push(card_to_candidate(
                                        card_state,
                                        day_window.now_utc,
                                        &goal.goal_id,
                                        PlannedTaskSource {
                                            goal_id: goal.goal_id.clone(),
                                            scope_kind: "material".into(),
                                            object_id: material_id.clone(),
                                            label: if c_priv {
                                                "Private material".into()
                                            } else {
                                                mat_view.material.title.clone()
                                            },
                                            is_private: c_priv,
                                        },
                                        c_priv,
                                    ));
                                }
                            }
                            // Uncovered / active recall candidate on this material scope.
                            recall_candidates.push(PlannerRecallCandidate {
                                candidate_id: format!("mat:{material_id}:{source_hash}"),
                                kind: if scoped_cards.is_empty() {
                                    PlannedTaskKind::Reading
                                } else {
                                    PlannedTaskKind::ActiveRecall
                                },
                                title: if owner_private {
                                    "Private material recall".into()
                                } else {
                                    format!("Recall: {}", mat_view.material.title)
                                },
                                estimated_seconds: DEFAULT_RECALL_SECONDS,
                                page_id: Some(mat_view.material.page_id.clone()),
                                material_id: Some(material_id.clone()),
                                source_hash: Some(source_hash.clone()),
                                page_ranges: ranges.clone(),
                                goal_ids: vec![goal.goal_id.clone()],
                                sources: vec![PlannedTaskSource {
                                    goal_id: goal.goal_id.clone(),
                                    scope_kind: "material".into(),
                                    object_id: material_id.clone(),
                                    label: if owner_private {
                                        "Private".into()
                                    } else {
                                        mat_view.material.title.clone()
                                    },
                                    is_private: owner_private,
                                }],
                                is_private: owner_private,
                            });
                        }
                    }
                }
            }
            goal_privacy.insert(goal.goal_id.clone(), goal_is_private);
        }

        let input = PlannerInput {
            day_window: day_window.clone(),
            goals,
            selected_goal_ids: selected_goal_ids.to_vec(),
            budget_seconds_override,
            avg_card_seconds,
            due_cards: card_candidates,
            mistakes,
            recall_candidates,
            events,
            scope_issues,
            goal_privacy,
        };
        Ok(compute_day_plan(&input))
    }

    pub fn preview_week_plan(
        &self,
        vault: &VaultStore,
        selected_goal_ids: &[String],
        day_windows: &[DayWindow],
        budget_seconds_override: Option<u32>,
        mistakes: &[PlannerMistakeCandidate],
    ) -> salt_types::SaltResult<WeekPlanPreview> {
        let mut days = Vec::with_capacity(day_windows.len());
        for w in day_windows {
            days.push(self.preview_day_plan(
                vault,
                selected_goal_ids,
                w,
                budget_seconds_override,
                mistakes.to_vec(),
            )?);
        }
        Ok(WeekPlanPreview { days })
    }
}

fn card_to_candidate(
    card: &FsrsCardState,
    now_utc: i64,
    goal_id: &str,
    source: PlannedTaskSource,
    is_private: bool,
) -> PlannerCardCandidate {
    PlannerCardCandidate {
        card_id: card.card_id.clone(),
        page_id: card.page_id.clone(),
        front: card.front.clone(),
        retrievability: compute_retrievability(card.stability, card.last_review_utc, now_utc),
        reps: card.reps,
        lapses: card.lapses,
        due_at_utc: card.due_at_utc,
        last_review_utc: card.last_review_utc,
        goal_ids: vec![goal_id.to_string()],
        sources: vec![source],
        is_private,
    }
}

/// Builds a planner-scoped review session allowing fewer than 5 cards (Section 2).
pub fn build_planner_review_card_order(
    vault: &VaultStore,
    intel: &IntelEngine,
    frozen_card_ids: &[String],
    as_of_utc_ms: Option<i64>,
) -> salt_types::SaltResult<salt_types::MicroSessionPlan> {
    let now = as_of_utc_ms.unwrap_or_else(salt_types::now_utc_ms);
    let (_, all_logs): (_, Vec<ReviewLog>) = vault.get_all_cards_and_logs();
    let avg_card_secs = estimate_avg_card_duration_secs(&all_logs);
    let all_cards = intel.list_all_cards()?;
    let by_id: HashMap<String, FsrsCardState> = all_cards
        .into_iter()
        .map(|c| (c.card_id.clone(), c))
        .collect();
    let mut cards = Vec::new();
    for cid in frozen_card_ids {
        if let Some(c) = by_id.get(cid) {
            let snap = vault.get_page_snapshot(&c.page_id).ok();
            let sources = vault.get_card_material_sources(&c.page_id, &c.card_id);
            let preferred = crate::atlas::pick_preferred_source(&sources, None);
            cards.push(crate::review_card_view_pub(
                c.clone(),
                snap.as_ref(),
                now,
                preferred,
            ));
        }
    }
    let estimated_seconds = (cards.len() as u32).saturating_mul(avg_card_secs);
    Ok(salt_types::MicroSessionPlan {
        session_id: format!("psess_{}", salt_types::new_ulid()),
        budget_seconds: estimated_seconds.max(avg_card_secs),
        estimated_seconds,
        total_due_count: cards.len() as u32,
        cards,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{ExamScheduleSlot, StudyGoalPolicy};

    fn make_goal(id: &str, title: &str, daily_minutes: u16, target_date: Option<&str>) -> StudyGoal {
        StudyGoal {
            goal_id: id.into(),
            revision: 1,
            title: title.into(),
            status: StudyGoalStatus::Active,
            start_date: "2026-12-01".into(),
            target_date: target_date.map(str::to_string),
            zone_id: "Asia/Shanghai".into(),
            daily_minutes,
            active_weekdays: vec![1, 2, 3, 4, 5, 6, 7],
            exam_schedule: Vec::new(),
            scopes: Vec::new(),
            policy: StudyGoalPolicy::default(),
            updated_at_utc: 1,
            updated_by_device_id: "devA".into(),
            parent_revision: None,
            conflict_candidates: Vec::new(),
        }
    }

    fn base_day() -> DayWindow {
        DayWindow {
            local_date: "2026-12-18".into(),
            weekday: 5,
            zone_id: "Asia/Shanghai".into(),
            day_start_utc: 1_700_000_000_000,
            day_end_utc: 1_700_000_000_000 + 86_400_000,
            now_utc: 1_700_000_000_000 + 36_000_000,
        }
    }

    /// Fixed acceptance fixture from Section 3.2:
    /// 45 min total, 5 min completed, 10 min pinned exam => 1,800s left.
    /// Initial buckets: 900s due, 540s mistakes, 360s recall.
    /// 40 due cards @ 18s = 720s (split 30 + 10); 180s surplus -> mistakes (540 + 180 = 720s = 6 x 120s).
    /// Final: 12 min review (9m + 3m), 12 min mistakes, 6 min recall, 10 min exam.
    #[test]
    fn fixed_45_minute_acceptance_fixture_matches_section_3_2() {
        let day = base_day();
        let mut goal = make_goal("goal_net", "Computer Networks", 45, Some("2027-01-01"));
        goal.exam_schedule.push(ExamScheduleSlot {
            slot_id: "slot_quiz".into(),
            title: "Chapter Quiz".into(),
            local_date: "2026-12-18".into(),
            duration_minutes: 10,
            pinned: true,
            paper_id: None,
        });

        let due_cards: Vec<PlannerCardCandidate> = (0..40)
            .map(|i| PlannerCardCandidate {
                card_id: format!("card_{i:02}"),
                page_id: "p1".into(),
                front: format!("Q{i}"),
                retrievability: 0.80,
                reps: 2,
                lapses: 0,
                due_at_utc: day.now_utc - 1000,
                last_review_utc: Some(day.day_start_utc - 86_400_000),
                goal_ids: vec!["goal_net".into()],
                sources: Vec::new(),
                is_private: false,
            })
            .collect();

        let mistakes: Vec<PlannerMistakeCandidate> = (0..6)
            .map(|i| PlannerMistakeCandidate {
                mistake_id: format!("m_{i}"),
                title: format!("Mistake {i}"),
                estimated_seconds: 120,
                due_for_retry_today: true,
                repeat_error_count: 1,
                last_attempt_utc: day.day_start_utc - 100_000 + i as i64,
                page_id: Some("p1".into()),
                material_id: None,
                source_hash: None,
                goal_ids: vec!["goal_net".into()],
                sources: Vec::new(),
                is_private: false,
            })
            .collect();

        let recall_candidates = vec![PlannerRecallCandidate {
            candidate_id: "rec_1".into(),
            kind: PlannedTaskKind::ActiveRecall,
            title: "Blank Recall".into(),
            estimated_seconds: 360,
            page_id: Some("p1".into()),
            material_id: None,
            source_hash: None,
            page_ranges: Vec::new(),
            goal_ids: vec!["goal_net".into()],
            sources: Vec::new(),
            is_private: false,
        }];

        let events = vec![PlanEvent {
            event_id: "e_done".into(),
            task_instance_id: "ti_done".into(),
            task_key: "prev".into(),
            goal_ids: vec!["goal_net".into()],
            kind: PlanEventKind::Completed,
            at_utc: day.day_start_utc + 600_000,
            local_date: day.local_date.clone(),
            device_id: "devA".into(),
            duration_seconds: 300,
            interval_start_utc: Some(day.day_start_utc + 300_000),
            interval_end_utc: Some(day.day_start_utc + 600_000),
            defer_until_date: None,
            evidence_id: Some("ev_prev".into()),
            frozen_card_ids: Vec::new(),
            frozen_mistake_ids: Vec::new(),
            scope_fingerprint: String::new(),
        }];

        let input = PlannerInput {
            day_window: day.clone(),
            goals: vec![goal],
            selected_goal_ids: vec![],
            budget_seconds_override: None,
            avg_card_seconds: 18,
            due_cards,
            mistakes,
            recall_candidates,
            events,
            scope_issues: Vec::new(),
            goal_privacy: HashMap::new(),
        };

        let preview = compute_day_plan(&input);
        assert_eq!(preview.total_budget_seconds, 2700);
        assert_eq!(preview.completed_seconds, 300);
        assert_eq!(preview.reserved_exam_seconds, 600);
        assert_eq!(preview.remaining_budget_seconds, 1800);
        assert_eq!(preview.due_bucket_seconds, 720);
        assert_eq!(preview.mistake_bucket_seconds, 720);
        assert_eq!(preview.recall_bucket_seconds, 360);

        let due_tasks: Vec<_> = preview
            .tasks
            .iter()
            .filter(|t| t.kind == PlannedTaskKind::DueReview)
            .collect();
        assert_eq!(due_tasks.len(), 2);
        assert_eq!(due_tasks[0].card_ids.len(), 30);
        assert_eq!(due_tasks[0].estimated_seconds, 540);
        assert_eq!(due_tasks[1].card_ids.len(), 10);
        assert_eq!(due_tasks[1].estimated_seconds, 180);

        let mistake_tasks: Vec<_> = preview
            .tasks
            .iter()
            .filter(|t| t.kind == PlannedTaskKind::MistakeRetry)
            .collect();
        assert_eq!(mistake_tasks.len(), 1);
        assert_eq!(mistake_tasks[0].mistake_ids.len(), 6);
        assert_eq!(mistake_tasks[0].estimated_seconds, 720);

        let recall_tasks: Vec<_> = preview
            .tasks
            .iter()
            .filter(|t| t.kind == PlannedTaskKind::ActiveRecall)
            .collect();
        assert_eq!(recall_tasks.len(), 1);
        assert_eq!(recall_tasks[0].estimated_seconds, 360);

        let exam_tasks: Vec<_> = preview
            .tasks
            .iter()
            .filter(|t| t.kind == PlannedTaskKind::PinnedExam)
            .collect();
        assert_eq!(exam_tasks.len(), 1);
        assert_eq!(exam_tasks[0].estimated_seconds, 600);

        // Deterministic across refreshes
        let preview2 = compute_day_plan(&input);
        assert_eq!(preview.plan_fingerprint, preview2.plan_fingerprint);

        // Completing the first segment on another device never inflates daily budget and removes only segment 1
        let mut input_after = input.clone();
        input_after.events.push(PlanEvent {
            event_id: "e_seg1".into(),
            task_instance_id: "ti_seg1".into(),
            task_key: due_tasks[0].task_key.clone(),
            goal_ids: vec!["goal_net".into()],
            kind: PlanEventKind::Completed,
            at_utc: day.day_start_utc + 1_200_000,
            local_date: day.local_date.clone(),
            device_id: "devB".into(),
            duration_seconds: 540,
            interval_start_utc: Some(day.day_start_utc + 660_000),
            interval_end_utc: Some(day.day_start_utc + 1_200_000),
            defer_until_date: None,
            evidence_id: Some("ev_seg1".into()),
            frozen_card_ids: due_tasks[0].card_ids.clone(),
            frozen_mistake_ids: Vec::new(),
            scope_fingerprint: due_tasks[0].scope_fingerprint.clone(),
        });
        let after = compute_day_plan(&input_after);
        assert_eq!(after.total_budget_seconds, 2700);
        assert_eq!(after.completed_seconds, 840);
        let rem_due: Vec<_> = after
            .tasks
            .iter()
            .filter(|t| t.kind == PlannedTaskKind::DueReview)
            .collect();
        assert_eq!(rem_due.len(), 1);
        assert_eq!(rem_due[0].card_ids.len(), 10);
    }

    #[test]
    fn planner_matrix_zero_one_card_rest_midnight_dst_multi_goal_dedup() {
        let mut day = base_day();
        // DST 23-hour day check
        day.day_end_utc = day.day_start_utc + 23 * 3_600_000;

        // Cross-midnight overlapping intervals only count clipped union within today
        let events = vec![
            PlanEvent {
                event_id: "e1".into(),
                task_instance_id: "t1".into(),
                task_key: "k1".into(),
                goal_ids: vec!["g1".into()],
                kind: PlanEventKind::Completed,
                at_utc: day.day_start_utc + 60_000,
                local_date: day.local_date.clone(),
                device_id: "devA".into(),
                duration_seconds: 600,
                interval_start_utc: Some(day.day_start_utc - 300_000), // 5m before midnight
                interval_end_utc: Some(day.day_start_utc + 300_000),   // 5m after midnight
                defer_until_date: None,
                evidence_id: None,
                frozen_card_ids: Vec::new(),
                frozen_mistake_ids: Vec::new(),
                scope_fingerprint: String::new(),
            },
            PlanEvent {
                event_id: "e2".into(),
                task_instance_id: "t2".into(),
                task_key: "k2".into(),
                goal_ids: vec!["g1".into()],
                kind: PlanEventKind::Completed,
                at_utc: day.day_start_utc + 420_000,
                local_date: day.local_date.clone(),
                device_id: "devB".into(),
                duration_seconds: 300,
                interval_start_utc: Some(day.day_start_utc + 120_000), // overlaps [120s..300s]
                interval_end_utc: Some(day.day_start_utc + 420_000),   // extends to 420s
                defer_until_date: None,
                evidence_id: None,
                frozen_card_ids: Vec::new(),
                frozen_mistake_ids: Vec::new(),
                scope_fingerprint: String::new(),
            },
        ];
        // Union on today is [0s..420s] = 420 seconds (NOT 600 + 300)!
        assert_eq!(compute_confirmed_study_seconds(&day, &events), 420);

        // Two goals sharing one card + rest day goal excluded
        let g1 = make_goal("g1", "Networks", 20, Some("2026-12-25"));
        let g2 = make_goal("g2", "OS", 20, Some("2026-12-25"));
        let mut rest_goal = make_goal("g_rest", "Rest", 30, Some("2026-12-25"));
        rest_goal.active_weekdays = vec![1, 2]; // day.weekday == 5 (Friday)

        let shared_card = PlannerCardCandidate {
            card_id: "shared_1".into(),
            page_id: "p1".into(),
            front: "Shared".into(),
            retrievability: 0.75,
            reps: 1,
            lapses: 0,
            due_at_utc: day.now_utc - 10,
            last_review_utc: None,
            goal_ids: vec!["g1".into(), "g2".into()],
            sources: Vec::new(),
            is_private: false,
        };

        // Zero budget -> 0 tasks, card listed in deferred_items
        let zero = compute_day_plan(&PlannerInput {
            day_window: day.clone(),
            goals: vec![g1.clone(), g2.clone(), rest_goal.clone()],
            selected_goal_ids: vec![],
            budget_seconds_override: Some(0),
            avg_card_seconds: 18,
            due_cards: vec![shared_card.clone()],
            mistakes: vec![],
            recall_candidates: vec![],
            events: vec![],
            scope_issues: vec![],
            goal_privacy: HashMap::new(),
        });
        assert!(zero.tasks.is_empty());
        assert_eq!(zero.deferred_items.len(), 1);
        assert_eq!(zero.deferred_items[0].reason_code, "single_card_exceeds_budget");
        // Rest goal is NOT in goal_budget_shares
        assert_eq!(zero.goal_budget_shares.len(), 2);

        // Budget enough for exactly 1 card (18s) -> planner allows < 5 cards AND deduplicates shared card across g1 & g2!
        let one = compute_day_plan(&PlannerInput {
            day_window: day,
            goals: vec![g1, g2, rest_goal],
            selected_goal_ids: vec![],
            budget_seconds_override: Some(20),
            avg_card_seconds: 18,
            due_cards: vec![shared_card.clone(), shared_card],
            mistakes: vec![],
            recall_candidates: vec![],
            events: vec![],
            scope_issues: vec![],
            goal_privacy: HashMap::new(),
        });
        assert_eq!(one.tasks.len(), 1);
        assert_eq!(one.tasks[0].card_ids, vec!["shared_1".to_string()]);
        assert_eq!(one.tasks[0].goal_ids, vec!["g1".to_string(), "g2".to_string()]);
        assert_eq!(one.tasks[0].estimated_seconds, 18);
    }
}
