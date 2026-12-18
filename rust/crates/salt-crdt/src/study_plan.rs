//! Vault-root CRDT storage for study goals (`study_goals`, `study_goal_revisions`) and
//! execution/progress facts (`plan_events`), separate from Salt Inbox (`inbox`).
use super::*;
use loro::{Container, LoroMap, LoroValue, ValueOrContainer};
use salt_types::{
    new_ulid, now_utc_ms, validate_study_id, GoalConflictChoice, PlanEvent, SaltError, SaltResult,
    StudyGoal, StudyGoalConflictCandidate, StudyGoalScope, StudyGoalStatus,
};
use std::collections::{BTreeMap, BTreeSet};

pub const STUDY_GOALS_CONTAINER: &str = "study_goals";
pub const STUDY_GOAL_REVISIONS_CONTAINER: &str = "study_goal_revisions";
pub const PLAN_EVENTS_CONTAINER: &str = "plan_events";

#[derive(Debug, Clone, Serialize, Deserialize)]
struct GoalVersionedConfig {
    start_date: String,
    #[serde(default)]
    target_date: Option<String>,
    zone_id: String,
    daily_minutes: u16,
    active_weekdays: Vec<u8>,
    #[serde(default)]
    exam_schedule: Vec<salt_types::ExamScheduleSlot>,
    #[serde(default)]
    scopes: Vec<StudyGoalScope>,
    #[serde(default)]
    policy: salt_types::StudyGoalPolicy,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct StoredGoalRevision {
    goal_id: String,
    revision: u64,
    #[serde(default)]
    parent_revision: Option<u64>,
    device_id: String,
    updated_at_utc: i64,
    goal: StudyGoal,
}

fn validate_ymd(value: &str, field: &str) -> SaltResult<()> {
    let bytes = value.as_bytes();
    if bytes.len() != 10
        || bytes[4] != b'-'
        || bytes[7] != b'-'
        || !bytes
            .iter()
            .enumerate()
            .all(|(i, b)| i == 4 || i == 7 || b.is_ascii_digit())
    {
        return Err(SaltError::InvalidInput(format!(
            "{field} must use YYYY-MM-DD format"
        )));
    }
    let year: i32 = value[0..4]
        .parse()
        .map_err(|_| SaltError::InvalidInput(format!("Invalid year in {field}")))?;
    let month: u32 = value[5..7]
        .parse()
        .map_err(|_| SaltError::InvalidInput(format!("Invalid month in {field}")))?;
    let day: u32 = value[8..10]
        .parse()
        .map_err(|_| SaltError::InvalidInput(format!("Invalid day in {field}")))?;
    if chrono::NaiveDate::from_ymd_opt(year, month, day).is_none() {
        return Err(SaltError::InvalidInput(format!(
            "{field} is not a valid calendar date"
        )));
    }
    Ok(())
}

pub fn validate_study_goal(goal: &mut StudyGoal) -> SaltResult<()> {
    goal.title = goal.title.trim().to_string();
    if goal.title.is_empty() || goal.title.chars().count() > 200 {
        return Err(SaltError::InvalidInput(
            "Study goal title must be 1..=200 characters".into(),
        ));
    }
    if goal.goal_id.trim().is_empty() {
        goal.goal_id = format!("goal_{}", new_ulid());
    }
    validate_study_id(&goal.goal_id)?;
    validate_ymd(&goal.start_date, "start_date")?;
    if let Some(target) = goal.target_date.as_deref() {
        validate_ymd(target, "target_date")?;
        if target < goal.start_date.as_str() {
            return Err(SaltError::InvalidInput(
                "target_date cannot be earlier than start_date".into(),
            ));
        }
    }
    if goal.zone_id.trim().is_empty() {
        goal.zone_id = "UTC".into();
    }
    if goal.daily_minutes > 24 * 60 {
        return Err(SaltError::InvalidInput(
            "daily_minutes cannot exceed 1440".into(),
        ));
    }
    if goal.active_weekdays.is_empty() {
        goal.active_weekdays = vec![1, 2, 3, 4, 5, 6, 7];
    } else {
        let mut days = BTreeSet::new();
        for d in &goal.active_weekdays {
            if !(1..=7).contains(d) {
                return Err(SaltError::InvalidInput(
                    "active_weekdays entries must be in 1..=7".into(),
                ));
            }
            days.insert(*d);
        }
        goal.active_weekdays = days.into_iter().collect();
    }
    for slot in &mut goal.exam_schedule {
        if slot.slot_id.trim().is_empty() {
            slot.slot_id = format!("slot_{}", new_ulid());
        }
        validate_ymd(&slot.local_date, "exam_schedule.local_date")?;
        if slot.duration_minutes == 0 || slot.duration_minutes > 180 {
            return Err(SaltError::InvalidInput(
                "Scheduled exam duration must be 1..=180 minutes".into(),
            ));
        }
    }
    for scope in &mut goal.scopes {
        match scope {
            StudyGoalScope::Page { page_id } => {
                if page_id.trim().is_empty() {
                    return Err(SaltError::InvalidInput("Goal page scope is empty".into()));
                }
            }
            StudyGoalScope::Tag { tag } => {
                *tag = tag.trim().trim_start_matches('#').to_string();
                if tag.is_empty() {
                    return Err(SaltError::InvalidInput("Goal tag scope is empty".into()));
                }
            }
            StudyGoalScope::Material {
                material_id,
                source_hash,
                ranges,
            } => {
                if material_id.trim().is_empty() {
                    return Err(SaltError::InvalidInput(
                        "Goal material scope material_id is empty".into(),
                    ));
                }
                if source_hash.trim().is_empty() {
                    return Err(SaltError::InvalidInput(
                        "Goal material scope source_hash is empty".into(),
                    ));
                }
                for r in ranges.iter() {
                    if r.end_page < r.start_page {
                        return Err(SaltError::InvalidInput(
                            "Invalid goal material page range".into(),
                        ));
                    }
                }
            }
        }
    }
    Ok(())
}

fn status_to_str(status: StudyGoalStatus) -> &'static str {
    match status {
        StudyGoalStatus::Active => "active",
        StudyGoalStatus::Paused => "paused",
        StudyGoalStatus::Completed => "completed",
        StudyGoalStatus::Archived => "archived",
    }
}

fn str_to_status(value: &str) -> StudyGoalStatus {
    match value {
        "paused" => StudyGoalStatus::Paused,
        "completed" => StudyGoalStatus::Completed,
        "archived" => StudyGoalStatus::Archived,
        _ => StudyGoalStatus::Active,
    }
}

fn write_goal_to_doc(
    doc: &LoroDoc,
    goal: &StudyGoal,
    resolved_keys: &[String],
) -> SaltResult<()> {
    let goals_map = doc.get_map(STUDY_GOALS_CONTAINER);
    let g_map: LoroMap = goals_map
        .ensure_mergeable_map(&goal.goal_id)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    let cfg = GoalVersionedConfig {
        start_date: goal.start_date.clone(),
        target_date: goal.target_date.clone(),
        zone_id: goal.zone_id.clone(),
        daily_minutes: goal.daily_minutes,
        active_weekdays: goal.active_weekdays.clone(),
        exam_schedule: goal.exam_schedule.clone(),
        scopes: goal.scopes.clone(),
        policy: goal.policy.clone(),
    };
    let cfg_json = serde_json::to_string(&cfg).map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("goal_id", goal.goal_id.as_str())
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("title", goal.title.as_str())
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("status", status_to_str(goal.status))
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("revision", goal.revision as i64)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("updated_at_utc", goal.updated_at_utc)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    g_map
        .insert("updated_by_device_id", goal.updated_by_device_id.as_str())
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    if let Some(parent) = goal.parent_revision {
        g_map
            .insert("parent_revision", parent as i64)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
    }
    g_map
        .insert("config_json", cfg_json)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    if !resolved_keys.is_empty() {
        let resolved_json =
            serde_json::to_string(resolved_keys).map_err(|e| SaltError::Crdt(e.to_string()))?;
        g_map
            .insert("resolved_keys_json", resolved_json)
            .map_err(|e| SaltError::Crdt(e.to_string()))?;
    }

    let rev_root = doc.get_map(STUDY_GOAL_REVISIONS_CONTAINER);
    let rev_key = format!(
        "{}:{:010}:{}",
        goal.goal_id, goal.revision, goal.updated_by_device_id
    );
    let mut clean_goal = goal.clone();
    clean_goal.conflict_candidates.clear();
    let stored = StoredGoalRevision {
        goal_id: goal.goal_id.clone(),
        revision: goal.revision,
        parent_revision: goal.parent_revision,
        device_id: goal.updated_by_device_id.clone(),
        updated_at_utc: goal.updated_at_utc,
        goal: clean_goal,
    };
    let rev_json = serde_json::to_string(&stored).map_err(|e| SaltError::Crdt(e.to_string()))?;
    rev_root
        .insert(&rev_key, rev_json)
        .map_err(|e| SaltError::Crdt(e.to_string()))?;
    Ok(())
}

fn read_revisions_by_goal(doc: &LoroDoc) -> BTreeMap<String, Vec<(String, StoredGoalRevision)>> {
    let mut out: BTreeMap<String, Vec<(String, StoredGoalRevision)>> = BTreeMap::new();
    let rev_root = doc.get_map(STUDY_GOAL_REVISIONS_CONTAINER);
    rev_root.for_each(|key, value| {
        let ValueOrContainer::Value(LoroValue::String(s)) = value else {
            return;
        };
        if let Ok(parsed) = serde_json::from_str::<StoredGoalRevision>(s.as_ref()) {
            out.entry(parsed.goal_id.clone())
                .or_default()
                .push((key.to_string(), parsed));
        }
    });
    for list in out.values_mut() {
        list.sort_by(|a, b| {
            b.1.revision
                .cmp(&a.1.revision)
                .then_with(|| b.1.updated_at_utc.cmp(&a.1.updated_at_utc))
                .then_with(|| a.0.cmp(&b.0))
        });
    }
    out
}

pub(crate) fn read_study_goals_from_doc(doc: &LoroDoc) -> Vec<StudyGoal> {
    let goals_map = doc.get_map(STUDY_GOALS_CONTAINER);
    let revisions_by_goal = read_revisions_by_goal(doc);
    let mut goals = Vec::new();
    goals_map.for_each(|goal_id, value| {
        let ValueOrContainer::Container(Container::Map(g_map)) = value else {
            return;
        };
        let deep = g_map.get_deep_value();
        let LoroValue::Map(m) = deep else {
            return;
        };
        let get_str = |k: &str| match m.get(k) {
            Some(LoroValue::String(s)) => Some(s.to_string()),
            _ => None,
        };
        let get_i64 = |k: &str| match m.get(k) {
            Some(LoroValue::I64(n)) => Some(*n),
            _ => None,
        };
        let Some(cfg_str) = get_str("config_json") else {
            return;
        };
        let Ok(cfg) = serde_json::from_str::<GoalVersionedConfig>(&cfg_str) else {
            return;
        };
        let resolved_keys: BTreeSet<String> = get_str("resolved_keys_json")
            .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
            .unwrap_or_default()
            .into_iter()
            .collect();

        let tip_revision = get_i64("revision").unwrap_or(1).max(0) as u64;
        let tip_device = get_str("updated_by_device_id").unwrap_or_default();
        let tip_updated = get_i64("updated_at_utc").unwrap_or(0);
        let tip_parent = get_i64("parent_revision").map(|v| v.max(0) as u64);
        let mut status = get_str("status")
            .as_deref()
            .map(str_to_status)
            .unwrap_or(StudyGoalStatus::Active);

        let mut conflict_candidates = Vec::new();
        if let Some(revs) = revisions_by_goal.get(goal_id) {
            // Find unresolved concurrent branches: any revision entry at or above the tip's
            // parent_revision (from a different device or sharing the same parent_revision)
            // that hasn't been explicitly superseded/resolved.
            let tip_key = format!("{goal_id}:{tip_revision:010}:{tip_device}");
            let mut ancestor_revs = BTreeSet::new();
            ancestor_revs.insert(tip_key.clone());
            // Walk parent chain for the winning tip
            let mut cur_parent = tip_parent;
            while let Some(p) = cur_parent {
                let mut found = None;
                for (rk, rv) in revs {
                    if rv.revision == p && !ancestor_revs.contains(rk) {
                        ancestor_revs.insert(rk.clone());
                        found = rv.parent_revision;
                        break;
                    }
                }
                cur_parent = found;
            }
            // Any revision NOT in resolved_keys and NOT in ancestor_revs that has no child
            // revision in `revs` is an unresolved concurrent head!
            let mut has_child: BTreeSet<(u64, String)> = BTreeSet::new();
            for (_, rv) in revs {
                if let Some(p) = rv.parent_revision {
                    has_child.insert((p, rv.device_id.clone()));
                }
            }
            let max_resolved_rev = revs
                .iter()
                .filter(|(k, _)| resolved_keys.contains(k))
                .map(|(_, r)| r.revision)
                .max()
                .unwrap_or(0);
            for (rk, rv) in revs {
                if ancestor_revs.contains(rk) || resolved_keys.contains(rk) {
                    continue;
                }
                if rv.revision <= max_resolved_rev && rv.revision < tip_revision {
                    continue;
                }
                if has_child.contains(&(rv.revision, rv.device_id.clone())) {
                    continue;
                }
                // Concurrent branch detected!
                // Section 6.1: paused status takes precedence over auto-scheduling;
                // archived/deleted is not undone by ordinary edits.
                if rv.goal.status == StudyGoalStatus::Archived {
                    status = StudyGoalStatus::Archived;
                } else if rv.goal.status == StudyGoalStatus::Paused
                    && status == StudyGoalStatus::Active
                {
                    status = StudyGoalStatus::Paused;
                }
                conflict_candidates.push(StudyGoalConflictCandidate {
                    revision: rv.revision,
                    device_id: rv.device_id.clone(),
                    updated_at_utc: rv.updated_at_utc,
                    goal: Box::new(rv.goal.clone()),
                });
            }
        }

        goals.push(StudyGoal {
            goal_id: get_str("goal_id").unwrap_or_else(|| goal_id.to_string()),
            revision: tip_revision,
            title: get_str("title").unwrap_or_else(|| "Study Goal".into()),
            status,
            start_date: cfg.start_date,
            target_date: cfg.target_date,
            zone_id: cfg.zone_id,
            daily_minutes: cfg.daily_minutes,
            active_weekdays: cfg.active_weekdays,
            exam_schedule: cfg.exam_schedule,
            scopes: cfg.scopes,
            policy: cfg.policy,
            updated_at_utc: tip_updated,
            updated_by_device_id: tip_device,
            parent_revision: tip_parent,
            conflict_candidates,
        });
    });

    goals.sort_by(|a, b| {
        b.updated_at_utc
            .cmp(&a.updated_at_utc)
            .then_with(|| a.goal_id.cmp(&b.goal_id))
    });
    goals
}

pub(crate) fn read_plan_events_from_doc(doc: &LoroDoc) -> Vec<PlanEvent> {
    let map = doc.get_map(PLAN_EVENTS_CONTAINER);
    let mut events = Vec::new();
    map.for_each(|_, value| {
        let ValueOrContainer::Value(LoroValue::String(s)) = value else {
            return;
        };
        if let Ok(event) = serde_json::from_str::<PlanEvent>(s.as_ref()) {
            events.push(event);
        }
    });
    events.sort_by(|a, b| {
        a.at_utc
            .cmp(&b.at_utc)
            .then_with(|| a.event_id.cmp(&b.event_id))
    });
    events
}

impl VaultStore {
    pub fn list_study_goals(&self) -> Vec<StudyGoal> {
        let root = self.root_doc.read();
        read_study_goals_from_doc(&root.doc)
    }

    pub fn get_study_goal(&self, goal_id: &str) -> Option<StudyGoal> {
        self.list_study_goals()
            .into_iter()
            .find(|g| g.goal_id == goal_id)
    }

    pub fn save_study_goal(
        &self,
        mut goal: StudyGoal,
        expected_revision: Option<u64>,
    ) -> SaltResult<StudyGoal> {
        let _maintenance = self.maintenance_read()?;
        validate_study_goal(&mut goal)?;
        let device_id = self.device_state().device_id;
        let now = now_utc_ms();

        let saved = {
            let mut root = self.root_doc.write();
            let existing = read_study_goals_from_doc(&root.doc)
                .into_iter()
                .find(|g| g.goal_id == goal.goal_id);
            let existing_resolved: Vec<String> = root
                .doc
                .get_map(STUDY_GOALS_CONTAINER)
                .get(&goal.goal_id)
                .and_then(|v| match v {
                    ValueOrContainer::Container(Container::Map(m)) => {
                        match m.get_deep_value() {
                            LoroValue::Map(map) => match map.get("resolved_keys_json") {
                                Some(LoroValue::String(s)) => {
                                    serde_json::from_str::<Vec<String>>(s.as_ref()).ok()
                                }
                                _ => None,
                            },
                            _ => None,
                        }
                    }
                    _ => None,
                })
                .unwrap_or_default();

            let (next_revision, parent_revision) = match (&existing, expected_revision) {
                (Some(cur), Some(exp)) if cur.revision != exp => {
                    return Err(SaltError::StaleRevision {
                        expected: exp,
                        actual: cur.revision,
                        detail: format!(
                            "Study goal {} was updated concurrently (expected rev {exp}, actual rev {})",
                            goal.goal_id, cur.revision
                        ),
                    });
                }
                (Some(cur), _) => {
                    if !cur.conflict_candidates.is_empty() {
                        return Err(SaltError::StaleRevision {
                            expected: expected_revision.unwrap_or(cur.revision),
                            actual: cur.revision,
                            detail: format!(
                                "Study goal {} has unresolved concurrent revisions; call resolve_goal_conflict",
                                goal.goal_id
                            ),
                        });
                    }
                    let max_rev = cur.revision;
                    (max_rev + 1, Some(cur.revision))
                }
                (None, Some(exp)) if exp != 0 => {
                    return Err(SaltError::StaleRevision {
                        expected: exp,
                        actual: 0,
                        detail: format!("Study goal {} does not exist yet", goal.goal_id),
                    });
                }
                (None, _) => (1, None),
            };

            goal.revision = next_revision;
            goal.parent_revision = parent_revision;
            goal.updated_at_utc = now;
            goal.updated_by_device_id = device_id;
            goal.conflict_candidates.clear();

            self.commit_root_edit(&mut root, |doc| {
                write_goal_to_doc(doc, &goal, &existing_resolved)
            })?;
            goal
        };

        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::StudyPlanUpdated);
        Ok(saved)
    }

    pub fn resolve_goal_conflict(
        &self,
        goal_id: &str,
        expected_parent_revisions: &[u64],
        choice: GoalConflictChoice,
    ) -> SaltResult<StudyGoal> {
        let _maintenance = self.maintenance_read()?;
        let device_id = self.device_state().device_id;
        let now = now_utc_ms();

        let resolved = {
            let mut root = self.root_doc.write();
            let current = read_study_goals_from_doc(&root.doc)
                .into_iter()
                .find(|g| g.goal_id == goal_id)
                .ok_or_else(|| SaltError::InvalidInput(format!("Study goal {goal_id} not found")))?;

            let mut observed_revs: BTreeSet<u64> = BTreeSet::new();
            observed_revs.insert(current.revision);
            for cand in &current.conflict_candidates {
                observed_revs.insert(cand.revision);
            }
            if !expected_parent_revisions.is_empty() {
                let expected_set: BTreeSet<u64> =
                    expected_parent_revisions.iter().copied().collect();
                if expected_set != observed_revs {
                    return Err(SaltError::StaleRevision {
                        expected: *expected_set.iter().max().unwrap_or(&0),
                        actual: *observed_revs.iter().max().unwrap_or(&0),
                        detail: "Goal conflict candidates changed; reload before resolving".into(),
                    });
                }
            }

            let mut next_goal = match choice {
                GoalConflictChoice::KeepCurrent => current.clone(),
                GoalConflictChoice::UseCandidate { revision } => current
                    .conflict_candidates
                    .iter()
                    .find(|c| c.revision == revision)
                    .map(|c| (*c.goal).clone())
                    .ok_or_else(|| {
                        SaltError::InvalidInput(format!(
                            "Conflict candidate revision {revision} not found"
                        ))
                    })?,
                GoalConflictChoice::MergeCustom { mut goal } => {
                    goal.goal_id = goal_id.to_string();
                    validate_study_goal(&mut goal)?;
                    *goal
                }
            };

            let max_rev = observed_revs.into_iter().max().unwrap_or(current.revision);
            next_goal.goal_id = goal_id.to_string();
            next_goal.revision = max_rev + 1;
            next_goal.parent_revision = Some(current.revision);
            next_goal.updated_at_utc = now;
            next_goal.updated_by_device_id = device_id;
            next_goal.conflict_candidates.clear();
            validate_study_goal(&mut next_goal)?;

            let all_rev_keys: Vec<String> = read_revisions_by_goal(&root.doc)
                .remove(goal_id)
                .unwrap_or_default()
                .into_iter()
                .map(|(k, _)| k)
                .collect();

            self.commit_root_edit(&mut root, |doc| {
                write_goal_to_doc(doc, &next_goal, &all_rev_keys)
            })?;
            next_goal
        };

        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::StudyPlanUpdated);
        Ok(resolved)
    }

    pub fn list_plan_events(&self, local_date: Option<&str>) -> Vec<PlanEvent> {
        let root = self.root_doc.read();
        let mut events = read_plan_events_from_doc(&root.doc);
        if let Some(date) = local_date {
            events.retain(|e| e.local_date == date);
        }
        events
    }

    pub fn record_plan_event(&self, mut event: PlanEvent) -> SaltResult<PlanEvent> {
        let _maintenance = self.maintenance_read()?;
        if event.event_id.trim().is_empty() {
            event.event_id = format!("pevt_{}", new_ulid());
        }
        validate_study_id(&event.event_id)?;
        if event.task_instance_id.trim().is_empty() {
            return Err(SaltError::InvalidInput(
                "PlanEvent task_instance_id is required".into(),
            ));
        }
        validate_ymd(&event.local_date, "local_date")?;
        if event.at_utc <= 0 {
            event.at_utc = now_utc_ms();
        }
        if event.device_id.trim().is_empty() {
            event.device_id = self.device_state().device_id;
        }

        let stored = {
            let mut root = self.root_doc.write();
            let existing = read_plan_events_from_doc(&root.doc)
                .into_iter()
                .find(|e| e.event_id == event.event_id);
            if let Some(prev) = existing {
                return Ok(prev);
            }
            let encoded =
                serde_json::to_string(&event).map_err(|e| SaltError::Crdt(e.to_string()))?;
            self.commit_root_edit(&mut root, |doc| {
                let map = doc.get_map(PLAN_EVENTS_CONTAINER);
                map.insert(&event.event_id, encoded)
                    .map_err(|e| SaltError::Crdt(e.to_string()))?;
                Ok(())
            })?;
            event
        };

        self.bump_sync_revision();
        let _ = self.events_tx.send(DocChangeEvent::StudyPlanUpdated);
        Ok(stored)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use salt_types::{
        new_ulid, now_utc_ms, FlashCard, GoalConflictChoice, PageMode, PlanEvent, PlanEventKind,
        ReviewLog, ReviewRating, StudyGoal, StudyGoalPolicy, StudyGoalScope, StudyGoalStatus,
    };

    fn temp_dir(tag: &str) -> PathBuf {
        let p = std::env::temp_dir().join(format!("saltnote-plan-{tag}-{}", new_ulid()));
        let _ = fs::create_dir_all(&p);
        p
    }

    fn sample_goal(id: &str, title: &str) -> StudyGoal {
        StudyGoal {
            goal_id: id.into(),
            revision: 0,
            title: title.into(),
            status: StudyGoalStatus::Active,
            start_date: "2026-12-01".into(),
            target_date: Some("2026-12-31".into()),
            zone_id: "Asia/Shanghai".into(),
            daily_minutes: 45,
            active_weekdays: vec![1, 2, 3, 4, 5, 6, 7],
            exam_schedule: Vec::new(),
            scopes: vec![StudyGoalScope::Tag {
                tag: "networks".into(),
            }],
            policy: StudyGoalPolicy::default(),
            updated_at_utc: 0,
            updated_by_device_id: String::new(),
            parent_revision: None,
            conflict_candidates: Vec::new(),
        }
    }

    #[test]
    fn goal_revision_conflict_paused_precedence_and_resolution_across_devices() {
        let dir_a = temp_dir("dev_a");
        let dir_b = temp_dir("dev_b");
        let a = VaultStore::open(&dir_a, Some("Device-A".into())).unwrap();
        let b = VaultStore::open(&dir_b, Some("Device-B".into())).unwrap();

        let created = a
            .save_study_goal(sample_goal("goal_net", "Networks"), None)
            .unwrap();
        assert_eq!(created.revision, 1);

        // Sync initial goal from A -> B
        let packets = a.export_all_page_packets().unwrap();
        for pkt in &packets {
            let bytes = serde_json::to_vec(pkt).unwrap();
            b.import_delta_packet_bytes(&bytes).unwrap();
        }
        assert_eq!(b.list_study_goals().len(), 1);

        // Stale revision rejected locally
        let mut stale = created.clone();
        stale.daily_minutes = 60;
        assert!(matches!(
            a.save_study_goal(stale, Some(0)),
            Err(SaltError::StaleRevision { expected: 0, actual: 1, .. })
        ));

        // Offline concurrent edits: A changes minutes to 60 (Active), B pauses goal (Paused)
        let mut edit_a = created.clone();
        edit_a.daily_minutes = 60;
        a.save_study_goal(edit_a, Some(1)).unwrap();

        let mut edit_b = created.clone();
        edit_b.status = StudyGoalStatus::Paused;
        edit_b.daily_minutes = 30;
        b.save_study_goal(edit_b, Some(1)).unwrap();

        // Sync both ways
        let pkts_a = a.export_all_page_packets().unwrap();
        let pkts_b = b.export_all_page_packets().unwrap();
        for pkt in &pkts_b {
            a.import_delta_packet_bytes(&serde_json::to_vec(pkt).unwrap())
                .unwrap();
        }
        for pkt in &pkts_a {
            b.import_delta_packet_bytes(&serde_json::to_vec(pkt).unwrap())
                .unwrap();
        }

        let goal_a = a.get_study_goal("goal_net").unwrap();
        assert_eq!(goal_a.status, StudyGoalStatus::Paused);
        assert_eq!(goal_a.conflict_candidates.len(), 1);

        // Resolve conflict by keeping custom merged 50-minute active goal
        let mut merged = goal_a.clone();
        merged.status = StudyGoalStatus::Active;
        merged.daily_minutes = 50;
        let resolved = a
            .resolve_goal_conflict(
                "goal_net",
                &[2],
                GoalConflictChoice::MergeCustom {
                    goal: Box::new(merged),
                },
            )
            .unwrap();
        assert_eq!(resolved.revision, 3);
        assert_eq!(resolved.daily_minutes, 50);
        assert_eq!(resolved.status, StudyGoalStatus::Active);
        assert!(a.get_study_goal("goal_net").unwrap().conflict_candidates.is_empty());

        let _ = fs::remove_dir_all(&dir_a);
        let _ = fs::remove_dir_all(&dir_b);
    }

    #[test]
    fn idempotent_review_log_and_partial_meta_update_preserve_tombstone() {
        let dir_a = temp_dir("meta_a");
        let dir_b = temp_dir("meta_b");
        let a = VaultStore::open(&dir_a, Some("A".into())).unwrap();
        let b = VaultStore::open(&dir_b, Some("B".into())).unwrap();

        let page = a
            .create_page("Physics", PageMode::Study, false, vec![], "Body")
            .unwrap();
        let card = FlashCard {
            card_id: "c_idem".into(),
            page_id: page.page_id.clone(),
            anchor_halo_id: None,
            front: "F=ma?".into(),
            back: "Newton 2nd".into(),
            created_at_utc: now_utc_ms(),
            archived: false,
            card_kind: "qa".into(),
            hint_text: None,
            misconception_note: None,
        };
        a.upsert_card(&card).unwrap();

        let log = ReviewLog {
            log_id: new_ulid(),
            card_id: card.card_id.clone(),
            rating: ReviewRating::Good,
            reviewed_at_utc: now_utc_ms(),
            duration_ms: 4000,
            device_id: a.device_state().device_id,
            operation_id: Some("op_btn_1".into()),
        };
        assert!(a.append_review_log_idempotent(&page.page_id, &log).unwrap());
        // Retrying same operation_id writes nothing
        let mut retry = log.clone();
        retry.log_id = new_ulid();
        assert!(!a.append_review_log_idempotent(&page.page_id, &retry).unwrap());
        let (_, logs) = a.get_page_cards_and_logs(&page.page_id).unwrap();
        assert_eq!(logs.len(), 1);

        // Sync to B, then A deletes while B updates title offline -> deletion must NOT be undone!
        for pkt in a.export_all_page_packets().unwrap() {
            b.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        a.delete_page(&page.page_id).unwrap();
        b.update_page_meta(&page.page_id, Some("Physics Renamed".into()), None, None, None)
            .unwrap();
        for pkt in b.export_all_page_packets().unwrap() {
            a.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        for pkt in a.export_all_page_packets().unwrap() {
            b.import_delta_packet_bytes(&serde_json::to_vec(&pkt).unwrap())
                .unwrap();
        }
        assert!(a.get_page_meta(&page.page_id).unwrap().is_deleted);
        assert!(b.get_page_meta(&page.page_id).unwrap().is_deleted);

        // Idempotent plan event
        let evt = PlanEvent {
            event_id: "evt_fixed_1".into(),
            task_instance_id: "ti_1".into(),
            task_key: "k1".into(),
            goal_ids: vec!["g1".into()],
            kind: PlanEventKind::Completed,
            at_utc: now_utc_ms(),
            local_date: "2026-12-18".into(),
            device_id: a.device_state().device_id,
            duration_seconds: 300,
            interval_start_utc: None,
            interval_end_utc: None,
            defer_until_date: None,
            evidence_id: Some("ev1".into()),
            frozen_card_ids: vec![],
            frozen_mistake_ids: vec![],
            scope_fingerprint: "fp".into(),
        };
        a.record_plan_event(evt.clone()).unwrap();
        a.record_plan_event(evt).unwrap();
        assert_eq!(a.list_plan_events(Some("2026-12-18")).len(), 1);

        let _ = fs::remove_dir_all(&dir_a);
        let _ = fs::remove_dir_all(&dir_b);
    }
}
