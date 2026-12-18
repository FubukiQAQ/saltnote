use crate::PageRange;
use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum StudyGoalStatus {
    #[default]
    Active,
    Paused,
    Completed,
    Archived,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum StudyGoalScope {
    Page {
        page_id: String,
    },
    Tag {
        tag: String,
    },
    Material {
        material_id: String,
        source_hash: String,
        #[serde(default)]
        ranges: Vec<PageRange>,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct StudyGoalPolicy {
    pub priority: u8,
    pub preferred_session_minutes: u16,
    pub allow_new_cards: bool,
}

impl Default for StudyGoalPolicy {
    fn default() -> Self {
        Self {
            priority: 2,
            preferred_session_minutes: 15,
            allow_new_cards: true,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ExamScheduleSlot {
    pub slot_id: String,
    pub title: String,
    /// Local calendar date `YYYY-MM-DD` in the goal/plan timezone.
    pub local_date: String,
    pub duration_minutes: u16,
    #[serde(default = "default_true")]
    pub pinned: bool,
    #[serde(default)]
    pub paper_id: Option<String>,
}

fn default_true() -> bool {
    true
}

fn default_daily_minutes() -> u16 {
    30
}

fn default_active_weekdays() -> Vec<u8> {
    vec![1, 2, 3, 4, 5, 6, 7]
}

fn default_zone_id() -> String {
    "UTC".to_string()
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StudyGoalConflictCandidate {
    pub revision: u64,
    pub device_id: String,
    pub updated_at_utc: i64,
    pub goal: Box<StudyGoal>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct StudyGoal {
    pub goal_id: String,
    #[serde(default)]
    pub revision: u64,
    pub title: String,
    #[serde(default)]
    pub status: StudyGoalStatus,
    /// Local calendar date `YYYY-MM-DD`.
    pub start_date: String,
    /// Inclusive local calendar target date `YYYY-MM-DD`, or `None` for ongoing daily study.
    #[serde(default)]
    pub target_date: Option<String>,
    #[serde(default = "default_zone_id")]
    pub zone_id: String,
    #[serde(default = "default_daily_minutes")]
    pub daily_minutes: u16,
    /// ISO weekdays (1 = Monday .. 7 = Sunday).
    #[serde(default = "default_active_weekdays")]
    pub active_weekdays: Vec<u8>,
    #[serde(default)]
    pub exam_schedule: Vec<ExamScheduleSlot>,
    #[serde(default)]
    pub scopes: Vec<StudyGoalScope>,
    #[serde(default)]
    pub policy: StudyGoalPolicy,
    #[serde(default)]
    pub updated_at_utc: i64,
    #[serde(default)]
    pub updated_by_device_id: String,
    #[serde(default)]
    pub parent_revision: Option<u64>,
    #[serde(default)]
    pub conflict_candidates: Vec<StudyGoalConflictCandidate>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum GoalConflictChoice {
    KeepCurrent,
    UseCandidate { revision: u64 },
    MergeCustom { goal: Box<StudyGoal> },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlanEventKind {
    Started,
    Paused,
    Resumed,
    Completed,
    Skipped,
    Deferred,
    PinnedExam,
    ManualReadingConfirmed,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PlanEvent {
    pub event_id: String,
    pub task_instance_id: String,
    #[serde(default)]
    pub task_key: String,
    #[serde(default)]
    pub goal_ids: Vec<String>,
    pub kind: PlanEventKind,
    pub at_utc: i64,
    /// Local calendar date `YYYY-MM-DD` in plan timezone.
    pub local_date: String,
    #[serde(default)]
    pub device_id: String,
    #[serde(default)]
    pub duration_seconds: u32,
    #[serde(default)]
    pub interval_start_utc: Option<i64>,
    #[serde(default)]
    pub interval_end_utc: Option<i64>,
    #[serde(default)]
    pub defer_until_date: Option<String>,
    #[serde(default)]
    pub evidence_id: Option<String>,
    #[serde(default)]
    pub frozen_card_ids: Vec<String>,
    #[serde(default)]
    pub frozen_mistake_ids: Vec<String>,
    #[serde(default)]
    pub scope_fingerprint: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DayWindow {
    /// Local calendar date `YYYY-MM-DD` in plan timezone.
    pub local_date: String,
    /// ISO weekday (1 = Monday .. 7 = Sunday).
    pub weekday: u8,
    #[serde(default = "default_zone_id")]
    pub zone_id: String,
    /// Inclusive UTC ms of local midnight start.
    pub day_start_utc: i64,
    /// Exclusive UTC ms of next local midnight (supports 23h/25h DST days).
    pub day_end_utc: i64,
    /// Current evaluation clock UTC ms.
    pub now_utc: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlannedTaskKind {
    PinnedExam,
    DueReview,
    MistakeRetry,
    ActiveRecall,
    Reading,
}

impl PlannedTaskKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::PinnedExam => "pinned_exam",
            Self::DueReview => "due_review",
            Self::MistakeRetry => "mistake_retry",
            Self::ActiveRecall => "active_recall",
            Self::Reading => "reading",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum PlannedTaskStatus {
    Pending,
    InProgress,
    Completed,
    Skipped,
    Deferred,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PlannedTaskSource {
    pub goal_id: String,
    pub scope_kind: String,
    pub object_id: String,
    pub label: String,
    #[serde(default)]
    pub is_private: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PlannedTask {
    pub task_key: String,
    #[serde(default)]
    pub task_instance_id: Option<String>,
    pub kind: PlannedTaskKind,
    pub status: PlannedTaskStatus,
    pub goal_ids: Vec<String>,
    pub segment_index: u32,
    pub estimated_seconds: u32,
    #[serde(default)]
    pub card_ids: Vec<String>,
    #[serde(default)]
    pub mistake_ids: Vec<String>,
    #[serde(default)]
    pub material_id: Option<String>,
    #[serde(default)]
    pub source_hash: Option<String>,
    #[serde(default)]
    pub page_ranges: Vec<PageRange>,
    #[serde(default)]
    pub page_id: Option<String>,
    #[serde(default)]
    pub exam_slot_id: Option<String>,
    pub title: String,
    pub reason: String,
    #[serde(default)]
    pub sources: Vec<PlannedTaskSource>,
    #[serde(default)]
    pub is_private: bool,
    pub scope_fingerprint: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct UnscheduledTaskItem {
    pub kind: PlannedTaskKind,
    pub goal_ids: Vec<String>,
    pub item_count: u32,
    pub estimated_seconds: u32,
    pub reason_code: String,
    pub reason: String,
    #[serde(default)]
    pub suggested_actions: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ScopeIssue {
    pub goal_id: String,
    pub scope_kind: String,
    pub object_id: String,
    pub code: String,
    pub message: String,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct GoalBudgetShare {
    pub goal_id: String,
    pub title: String,
    pub allocated_seconds: u32,
    pub cap_seconds: u32,
    #[serde(default)]
    pub days_remaining: Option<i64>,
    #[serde(default)]
    pub is_private: bool,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DayPlanPreview {
    pub plan_fingerprint: String,
    pub local_date: String,
    pub zone_id: String,
    pub total_budget_seconds: u32,
    pub completed_seconds: u32,
    pub reserved_exam_seconds: u32,
    pub remaining_budget_seconds: u32,
    pub due_bucket_seconds: u32,
    pub mistake_bucket_seconds: u32,
    pub recall_bucket_seconds: u32,
    pub avg_card_seconds: u32,
    pub tasks: Vec<PlannedTask>,
    #[serde(default)]
    pub deferred_items: Vec<UnscheduledTaskItem>,
    #[serde(default)]
    pub scope_issues: Vec<ScopeIssue>,
    #[serde(default)]
    pub goal_budget_shares: Vec<GoalBudgetShare>,
    #[serde(default)]
    pub backlog_warning: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct WeekPlanPreview {
    pub days: Vec<DayPlanPreview>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BeginTaskRequest {
    pub task_key: String,
    pub plan_fingerprint: String,
    pub goal_ids: Vec<String>,
    pub local_date: String,
    pub kind: PlannedTaskKind,
    #[serde(default)]
    pub scope_fingerprint: String,
    #[serde(default)]
    pub card_ids: Vec<String>,
    #[serde(default)]
    pub mistake_ids: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct TaskInstance {
    pub task_instance_id: String,
    pub task_key: String,
    pub goal_ids: Vec<String>,
    pub local_date: String,
    pub kind: PlannedTaskKind,
    #[serde(default)]
    pub frozen_card_ids: Vec<String>,
    #[serde(default)]
    pub frozen_mistake_ids: Vec<String>,
    pub started_at_utc: i64,
    #[serde(default)]
    pub elapsed_seconds: u32,
    pub status: PlannedTaskStatus,
}
