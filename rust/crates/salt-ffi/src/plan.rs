//! UniFFI bindings for Study Goals, Daily/7-Day Planner, Task Instances & Idempotent Reviews.
use super::{FfiError, SaltEngine};
use salt_types::{
    new_ulid, now_utc_ms, BeginTaskRequest, DayWindow, GoalConflictChoice, PlanEvent,
    PlanEventKind, PlannedTaskStatus, ReviewLog, ReviewRating, SaltError, StudyGoal, TaskInstance,
};

fn parse_json<T: serde::de::DeserializeOwned>(raw: &str) -> Result<T, FfiError> {
    serde_json::from_str(raw).map_err(|e| FfiError::InvalidInput {
        detail: format!("Invalid JSON payload: {e}"),
    })
}

fn encode_json<T: serde::Serialize>(value: &T) -> Result<String, FfiError> {
    serde_json::to_string(value).map_err(|e| FfiError::Internal {
        detail: format!("JSON serialization failed: {e}"),
    })
}

#[uniffi::export]
impl SaltEngine {
    pub fn list_study_goals_json(&self) -> Result<String, FfiError> {
        encode_json(&self.vault.list_study_goals())
    }

    pub fn save_study_goal_json(
        &self,
        goal_json: String,
        expected_revision: Option<u64>,
    ) -> Result<String, FfiError> {
        let goal: StudyGoal = parse_json(&goal_json)?;
        let saved = self.vault.save_study_goal(goal, expected_revision)?;
        encode_json(&saved)
    }

    pub fn resolve_goal_conflict_json(
        &self,
        goal_id: String,
        expected_parents_json: String,
        choice_json: String,
    ) -> Result<String, FfiError> {
        let parents: Vec<u64> = parse_json(&expected_parents_json)?;
        let choice: GoalConflictChoice = parse_json(&choice_json)?;
        let resolved = self
            .vault
            .resolve_goal_conflict(&goal_id, &parents, choice)?;
        encode_json(&resolved)
    }

    pub fn preview_day_plan_json(
        &self,
        goal_ids_json: String,
        day_window_json: String,
        budget_seconds: Option<u32>,
    ) -> Result<String, FfiError> {
        let goal_ids: Vec<String> = parse_json(&goal_ids_json)?;
        let day_window: DayWindow = parse_json(&day_window_json)?;
        let mistakes = self
            .intel
            .planner_mistake_candidates(&self.vault, &day_window.local_date);
        let preview = self.intel.preview_day_plan(
            &self.vault,
            &goal_ids,
            &day_window,
            budget_seconds,
            mistakes,
        )?;
        encode_json(&preview)
    }

    pub fn preview_week_plan_json(
        &self,
        goal_ids_json: String,
        day_windows_json: String,
        budget_seconds: Option<u32>,
    ) -> Result<String, FfiError> {
        let goal_ids: Vec<String> = parse_json(&goal_ids_json)?;
        let day_windows: Vec<DayWindow> = parse_json(&day_windows_json)?;
        let first_date = day_windows
            .first()
            .map(|w| w.local_date.as_str())
            .unwrap_or("1970-01-01");
        let mistakes = self.intel.planner_mistake_candidates(&self.vault, first_date);
        let preview = self.intel.preview_week_plan(
            &self.vault,
            &goal_ids,
            &day_windows,
            budget_seconds,
            &mistakes,
        )?;
        encode_json(&preview)
    }

    pub fn begin_plan_task_json(&self, request_json: String) -> Result<String, FfiError> {
        let req: BeginTaskRequest = parse_json(&request_json)?;
        if req.task_key.trim().is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "task_key cannot be empty".into(),
            });
        }
        // Reuse existing active task instance for the same task_key if already started today.
        let existing_events = self.vault.list_plan_events(Some(&req.local_date));
        let mut active_start: Option<PlanEvent> = None;
        let mut finished: std::collections::HashSet<String> = std::collections::HashSet::new();
        for ev in &existing_events {
            if matches!(
                ev.kind,
                PlanEventKind::Completed | PlanEventKind::Skipped | PlanEventKind::ManualReadingConfirmed
            ) {
                finished.insert(ev.task_instance_id.clone());
            } else if ev.kind == PlanEventKind::Started && ev.task_key == req.task_key {
                active_start = Some(ev.clone());
            }
        }
        if let Some(ev) = active_start.filter(|e| !finished.contains(&e.task_instance_id)) {
            let elapsed: u32 = existing_events
                .iter()
                .filter(|e| e.task_instance_id == ev.task_instance_id)
                .map(|e| e.duration_seconds)
                .sum();
            return encode_json(&TaskInstance {
                task_instance_id: ev.task_instance_id,
                task_key: ev.task_key,
                goal_ids: ev.goal_ids,
                local_date: ev.local_date,
                kind: req.kind,
                frozen_card_ids: ev.frozen_card_ids,
                frozen_mistake_ids: ev.frozen_mistake_ids,
                started_at_utc: ev.at_utc,
                elapsed_seconds: elapsed,
                status: PlannedTaskStatus::InProgress,
            });
        }

        let now = now_utc_ms();
        let instance_id = format!("tinst_{}", new_ulid());
        let event = PlanEvent {
            event_id: format!("pevt_{}", new_ulid()),
            task_instance_id: instance_id.clone(),
            task_key: req.task_key.clone(),
            goal_ids: req.goal_ids.clone(),
            kind: PlanEventKind::Started,
            at_utc: now,
            local_date: req.local_date.clone(),
            device_id: self.vault.device_state().device_id,
            duration_seconds: 0,
            interval_start_utc: Some(now),
            interval_end_utc: None,
            defer_until_date: None,
            evidence_id: None,
            frozen_card_ids: req.card_ids.clone(),
            frozen_mistake_ids: req.mistake_ids.clone(),
            scope_fingerprint: req.scope_fingerprint,
        };
        self.vault.record_plan_event(event)?;
        encode_json(&TaskInstance {
            task_instance_id: instance_id,
            task_key: req.task_key,
            goal_ids: req.goal_ids,
            local_date: req.local_date,
            kind: req.kind,
            frozen_card_ids: req.card_ids,
            frozen_mistake_ids: req.mistake_ids,
            started_at_utc: now,
            elapsed_seconds: 0,
            status: PlannedTaskStatus::InProgress,
        })
    }

    pub fn record_plan_event_json(&self, event_json: String) -> Result<String, FfiError> {
        let event: PlanEvent = parse_json(&event_json)?;
        let stored = self.vault.record_plan_event(event)?;
        encode_json(&stored)
    }

    pub fn list_plan_events_json(&self, local_date: Option<String>) -> Result<String, FfiError> {
        encode_json(&self.vault.list_plan_events(local_date.as_deref()))
    }

    pub fn build_planner_review_session_json(
        &self,
        card_ids_json: String,
        as_of_utc_ms: Option<i64>,
    ) -> Result<String, FfiError> {
        let card_ids: Vec<String> = parse_json(&card_ids_json)?;
        let plan = salt_intel::planner::build_planner_review_card_order(
            &self.vault,
            &self.intel,
            &card_ids,
            as_of_utc_ms,
        )?;
        encode_json(&plan)
    }

    /// Idempotent FSRS card review submission keyed by `review_operation_id`.
    /// If WAL write succeeds but derived index refresh fails, returns `saved_index_pending` so
    /// caller retries index refresh rather than duplicating the review log.
    pub fn submit_card_review_with_op(
        &self,
        page_id: String,
        card_id: String,
        rating: u8,
        duration_ms: u32,
        review_operation_id: String,
    ) -> Result<String, FfiError> {
        let op_id = review_operation_id.trim();
        if op_id.is_empty() {
            return Err(FfiError::InvalidInput {
                detail: "review_operation_id cannot be empty".into(),
            });
        }
        let parsed = ReviewRating::from_u8(rating)?;
        let dev = self.vault.device_state();
        let log = ReviewLog {
            log_id: new_ulid(),
            card_id: card_id.clone(),
            rating: parsed,
            reviewed_at_utc: now_utc_ms(),
            duration_ms,
            device_id: dev.device_id,
            operation_id: Some(op_id.to_string()),
        };
        let _ = self.vault.append_review_log_idempotent(&page_id, &log)?;
        let states = self
            .intel
            .refresh_card_outputs(&self.vault, &page_id)
            .map_err(|err| {
                SaltError::SavedIndexPending {
                    operation_id: op_id.to_string(),
                    detail: format!("Review saved to WAL; derived index refresh failed: {err}"),
                }
            })?;
        let updated = states
            .into_iter()
            .find(|s| s.card_id == card_id)
            .ok_or_else(|| FfiError::NotFound {
                detail: "Card state not found after review".into(),
            })?;
        encode_json(&updated)
    }
}
