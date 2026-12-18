package com.saltnote.bridge

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

@Serializable
enum class StudyGoalStatusDto {
    @SerialName("active") Active,
    @SerialName("paused") Paused,
    @SerialName("completed") Completed,
    @SerialName("archived") Archived,
}

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed class StudyGoalScopeDto {
    @Serializable
    @SerialName("page")
    data class Page(@SerialName("page_id") val pageId: String) : StudyGoalScopeDto()

    @Serializable
    @SerialName("tag")
    data class Tag(val tag: String) : StudyGoalScopeDto()

    @Serializable
    @SerialName("material")
    data class Material(
        @SerialName("material_id") val materialId: String,
        @SerialName("source_hash") val sourceHash: String,
        val ranges: List<PageRangeDto> = emptyList(),
    ) : StudyGoalScopeDto()
}

@Serializable
data class StudyGoalPolicyDto(
    val priority: Int = 2,
    @SerialName("preferred_session_minutes") val preferredSessionMinutes: Int = 15,
    @SerialName("allow_new_cards") val allowNewCards: Boolean = true,
)

@Serializable
data class ExamScheduleSlotDto(
    @SerialName("slot_id") val slotId: String = "",
    val title: String,
    @SerialName("local_date") val localDate: String,
    @SerialName("duration_minutes") val durationMinutes: Int,
    val pinned: Boolean = true,
    @SerialName("paper_id") val paperId: String? = null,
)

@Serializable
data class StudyGoalConflictCandidateDto(
    val revision: Long,
    @SerialName("device_id") val deviceId: String,
    @SerialName("updated_at_utc") val updatedAtUtc: Long,
    val goal: StudyGoalDto,
)

@Serializable
data class StudyGoalDto(
    @SerialName("goal_id") val goalId: String = "",
    val revision: Long = 0,
    val title: String,
    val status: StudyGoalStatusDto = StudyGoalStatusDto.Active,
    @SerialName("start_date") val startDate: String,
    @SerialName("target_date") val targetDate: String? = null,
    @SerialName("zone_id") val zoneId: String = "UTC",
    @SerialName("daily_minutes") val dailyMinutes: Int = 30,
    @SerialName("active_weekdays") val activeWeekdays: List<Int> = listOf(1, 2, 3, 4, 5, 6, 7),
    @SerialName("exam_schedule") val examSchedule: List<ExamScheduleSlotDto> = emptyList(),
    val scopes: List<StudyGoalScopeDto> = emptyList(),
    val policy: StudyGoalPolicyDto = StudyGoalPolicyDto(),
    @SerialName("updated_at_utc") val updatedAtUtc: Long = 0,
    @SerialName("updated_by_device_id") val updatedByDeviceId: String = "",
    @SerialName("parent_revision") val parentRevision: Long? = null,
    @SerialName("conflict_candidates") val conflictCandidates: List<StudyGoalConflictCandidateDto> = emptyList(),
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed class GoalConflictChoiceDto {
    @Serializable
    @SerialName("keep_current")
    data object KeepCurrent : GoalConflictChoiceDto()

    @Serializable
    @SerialName("use_candidate")
    data class UseCandidate(val revision: Long) : GoalConflictChoiceDto()

    @Serializable
    @SerialName("merge_custom")
    data class MergeCustom(val goal: StudyGoalDto) : GoalConflictChoiceDto()
}

@Serializable
enum class PlanEventKindDto {
    @SerialName("started") Started,
    @SerialName("paused") Paused,
    @SerialName("resumed") Resumed,
    @SerialName("completed") Completed,
    @SerialName("skipped") Skipped,
    @SerialName("deferred") Deferred,
    @SerialName("pinned_exam") PinnedExam,
    @SerialName("manual_reading_confirmed") ManualReadingConfirmed,
}

@Serializable
data class PlanEventDto(
    @SerialName("event_id") val eventId: String = "",
    @SerialName("task_instance_id") val taskInstanceId: String,
    @SerialName("task_key") val taskKey: String = "",
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    val kind: PlanEventKindDto,
    @SerialName("at_utc") val atUtc: Long = 0,
    @SerialName("local_date") val localDate: String,
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("duration_seconds") val durationSeconds: Int = 0,
    @SerialName("interval_start_utc") val intervalStartUtc: Long? = null,
    @SerialName("interval_end_utc") val intervalEndUtc: Long? = null,
    @SerialName("defer_until_date") val deferUntilDate: String? = null,
    @SerialName("evidence_id") val evidenceId: String? = null,
    @SerialName("frozen_card_ids") val frozenCardIds: List<String> = emptyList(),
    @SerialName("frozen_mistake_ids") val frozenMistakeIds: List<String> = emptyList(),
    @SerialName("scope_fingerprint") val scopeFingerprint: String = "",
)

@Serializable
data class DayWindowDto(
    @SerialName("local_date") val localDate: String,
    val weekday: Int,
    @SerialName("zone_id") val zoneId: String = "UTC",
    @SerialName("day_start_utc") val dayStartUtc: Long,
    @SerialName("day_end_utc") val dayEndUtc: Long,
    @SerialName("now_utc") val nowUtc: Long,
)

@Serializable
enum class PlannedTaskKindDto {
    @SerialName("pinned_exam") PinnedExam,
    @SerialName("due_review") DueReview,
    @SerialName("mistake_retry") MistakeRetry,
    @SerialName("active_recall") ActiveRecall,
    @SerialName("reading") Reading,
}

@Serializable
enum class PlannedTaskStatusDto {
    @SerialName("pending") Pending,
    @SerialName("in_progress") InProgress,
    @SerialName("completed") Completed,
    @SerialName("skipped") Skipped,
    @SerialName("deferred") Deferred,
}

@Serializable
data class PlannedTaskSourceDto(
    @SerialName("goal_id") val goalId: String,
    @SerialName("scope_kind") val scopeKind: String,
    @SerialName("object_id") val objectId: String,
    val label: String,
    @SerialName("is_private") val isPrivate: Boolean = false,
)

@Serializable
data class PlannedTaskDto(
    @SerialName("task_key") val taskKey: String,
    @SerialName("task_instance_id") val taskInstanceId: String? = null,
    val kind: PlannedTaskKindDto,
    val status: PlannedTaskStatusDto,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("segment_index") val segmentIndex: Int = 0,
    @SerialName("estimated_seconds") val estimatedSeconds: Int = 0,
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    @SerialName("mistake_ids") val mistakeIds: List<String> = emptyList(),
    @SerialName("material_id") val materialId: String? = null,
    @SerialName("source_hash") val sourceHash: String? = null,
    @SerialName("page_ranges") val pageRanges: List<PageRangeDto> = emptyList(),
    @SerialName("page_id") val pageId: String? = null,
    @SerialName("exam_slot_id") val examSlotId: String? = null,
    val title: String,
    val reason: String,
    val sources: List<PlannedTaskSourceDto> = emptyList(),
    @SerialName("is_private") val isPrivate: Boolean = false,
    @SerialName("scope_fingerprint") val scopeFingerprint: String = "",
)

@Serializable
data class UnscheduledTaskItemDto(
    val kind: PlannedTaskKindDto,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("item_count") val itemCount: Int = 0,
    @SerialName("estimated_seconds") val estimatedSeconds: Int = 0,
    @SerialName("reason_code") val reasonCode: String = "",
    val reason: String = "",
    @SerialName("suggested_actions") val suggestedActions: List<String> = emptyList(),
)

@Serializable
data class ScopeIssueDto(
    @SerialName("goal_id") val goalId: String,
    @SerialName("scope_kind") val scopeKind: String,
    @SerialName("object_id") val objectId: String,
    val code: String,
    val message: String,
)

@Serializable
data class GoalBudgetShareDto(
    @SerialName("goal_id") val goalId: String,
    val title: String,
    @SerialName("allocated_seconds") val allocatedSeconds: Int = 0,
    @SerialName("cap_seconds") val capSeconds: Int = 0,
    @SerialName("days_remaining") val daysRemaining: Long? = null,
    @SerialName("is_private") val isPrivate: Boolean = false,
)

@Serializable
data class DayPlanPreviewDto(
    @SerialName("plan_fingerprint") val planFingerprint: String = "",
    @SerialName("local_date") val localDate: String = "",
    @SerialName("zone_id") val zoneId: String = "UTC",
    @SerialName("total_budget_seconds") val totalBudgetSeconds: Int = 0,
    @SerialName("completed_seconds") val completedSeconds: Int = 0,
    @SerialName("reserved_exam_seconds") val reservedExamSeconds: Int = 0,
    @SerialName("remaining_budget_seconds") val remainingBudgetSeconds: Int = 0,
    @SerialName("due_bucket_seconds") val dueBucketSeconds: Int = 0,
    @SerialName("mistake_bucket_seconds") val mistakeBucketSeconds: Int = 0,
    @SerialName("recall_bucket_seconds") val recallBucketSeconds: Int = 0,
    @SerialName("avg_card_seconds") val avgCardSeconds: Int = 18,
    val tasks: List<PlannedTaskDto> = emptyList(),
    @SerialName("deferred_items") val deferredItems: List<UnscheduledTaskItemDto> = emptyList(),
    @SerialName("scope_issues") val scopeIssues: List<ScopeIssueDto> = emptyList(),
    @SerialName("goal_budget_shares") val goalBudgetShares: List<GoalBudgetShareDto> = emptyList(),
    @SerialName("backlog_warning") val backlogWarning: String? = null,
)

@Serializable
data class WeekPlanPreviewDto(
    val days: List<DayPlanPreviewDto> = emptyList(),
)

@Serializable
data class BeginTaskRequestDto(
    @SerialName("task_key") val taskKey: String,
    @SerialName("plan_fingerprint") val planFingerprint: String,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("local_date") val localDate: String,
    val kind: PlannedTaskKindDto,
    @SerialName("scope_fingerprint") val scopeFingerprint: String = "",
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    @SerialName("mistake_ids") val mistakeIds: List<String> = emptyList(),
)

@Serializable
data class TaskInstanceDto(
    @SerialName("task_instance_id") val taskInstanceId: String,
    @SerialName("task_key") val taskKey: String,
    @SerialName("goal_ids") val goalIds: List<String> = emptyList(),
    @SerialName("local_date") val localDate: String,
    val kind: PlannedTaskKindDto,
    @SerialName("frozen_card_ids") val frozenCardIds: List<String> = emptyList(),
    @SerialName("frozen_mistake_ids") val frozenMistakeIds: List<String> = emptyList(),
    @SerialName("started_at_utc") val startedAtUtc: Long = 0,
    @SerialName("elapsed_seconds") val elapsedSeconds: Int = 0,
    val status: PlannedTaskStatusDto = PlannedTaskStatusDto.InProgress,
)
